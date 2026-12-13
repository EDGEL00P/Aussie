# Nuvio-KE playback tuning (source read)

Repo: https://github.com/Arshad-Kamal/Nuvio-KE, cloned at `29c70d5` (main), GPL-3.0.
It is a second-generation fork of Nuvio (via ysosrs123/NuvioTV-Fork) with **debrid removed
on purpose**: no in-app debrid sign-in, no debrid library, no scrapers. Debrid still works,
but only as Stremio addons returning direct URLs. What makes it relevant here is the
playback layer, which is tuned hard for 4K remuxes on small-RAM Android TV boxes (the
reference device is a 2 GB Shield).

## Memory model (`core/player/MemoryBudget.kt`)

- Heap budget ratio 0.65 on heaps < 512 MB, 0.85 above; low-heap devices reserve a flat
  210 MB for UI/decoder/caches before handing the rest to the buffer allocator.
- Buffer target in 25 MB steps, default 50 MB, slider 25 MB..4 GB, but hard tier caps:
  - chunks 8–32 MB; **16 MB max on the ≤2 GB RAM tier**;
  - target buffer **100 MB max on the ≤2 GB tier** (a 150 MB target on the 2 GB Shield
    was killed by lmkd after Live TV);
  - prefetch depth 2c..4c chunks, session headroom +2 low-RAM / +4 high-RAM.
- `parallelOverheadMb = (connections + 2) * chunkMb`; `enforce()` reduces chunk first,
  buffer only as a last resort. Everything (slider, estimate, runtime, sweep) reads the
  same helper, so the number the UI shows is the number the player allocates.

## Buffer engine (`core/player/BitrateAwareLoadControl.kt`)

Subclass of media3 `DefaultLoadControl` where `calculateTargetBufferBytes` returns the
device memory budget rather than a bitrate-derived size. The comment is the useful part:
sizing the target from advertised bitrate starved variable-bitrate peaks, so time
(max buffer duration) is the real limit and bytes are only the memory cap. It also
notes that media3 reads back-buffer duration once in the constructor — a runtime setter
is silently inert.

`ShieldPreset`: target 200 MB, max buffer 120 s, 4 connections × 16 MB chunks, back buffer
0, on the 2 GB tier clamped to 100 MB (~196 MB total). Measured reference: 63 Mbit/s 4K
remux.

## Parallel HTTP range reader (`core/player/ParallelRangeDataSource.kt`)

Instead of one OkHttp stream, N connections each fetch a fixed chunk (8–32 MB) as HTTP
range requests; a scheduler keeps a prefetch window ahead of the playhead, adapts depth
multiplicatively on rate-limit responses (429/503) and restores it when quiet, requires
"earned prefetch" (bytes served sequentially before lookahead is granted), and caps
in-flight chunks per session. This is what makes a 60–100 Mbit/s remux seekable on a
50–100 Mbit Wi-Fi link.

## Per-service network sweep (`core/network/StreamSweepEngine.kt`)

The most transferable idea: measure the actual CDN, not the nominal connection.

- One table **per streaming service** (host's last two labels, e.g. `real-debrid.com`),
  with the request domain aliased to the serving domain after redirects; a Wi-Fi/Ethernet
  change invalidates the table.
- Stages: single-connection baseline → chunk ladder → connection climb 3 → 4 → 8 → 16 →
  neighbour refinement; HTTP/2 vs HTTP/1.1 A/B; stops when the baseline alone clears
  2× the film bitrate, or after 12 parallel passes.
- Target 2.0× the title bitrate with a 0.95 sufficiency tolerance (bar ≈ 1.9×);
  trade rule: a costlier row must buy ≥1.5× bitrate **and** ≥5 s more buffer.
- Stability needs ≥4 measurement windows and ≥2 passes; retries pause 15 s, then 45 s,
  capped at a 90 s budget; every cell is memory-gated before it runs.
- Film bitrate is estimated as `size × 8 / runtime` because no addon reports a bitrate;
  estimates above 150 Mbit/s are treated as bad metadata.

## Per-play selection (`core/assessment/ServiceNetworkTable.kt`)

`choose()` picks the **cheapest row (least parallel memory) whose measured throughput
reaches 1.9× the film's bitrate**; if none, the fastest row, flagged `mayStall` when it is
below 1×. A row is discarded if the memory gate had to thin it (fewer connections or a
smaller chunk than measured), because then it is not the configuration that was tested.
The chosen config is applied as a copy of settings, not written back.

This is the closest thing in the ecosystem to "fine-tuned": a measured throughput table
per CDN, a 2× headroom rule, and memory-bounded chunk/connection choices.

## Sanity and UX checks

- `RuntimeMismatchPolicy`: warn (not block) when the decoded duration differs from the
  metadata runtime by more than **10% for films / 35% for episodes**, with a 60 s floor,
  only within the first 60 s of playback and never on resume. Protects against an addon
  serving a different title under the same name.
- Details page shows a "Ready" line with the best source's resolution, HDR and audio, so
  the user knows what will actually play.
- Audio: per-format bitstream toggles (for receivers that claim a format then play
  silence), MAT packing for TrueHD, audio diagnostics; frame-rate matching driven by
  display capability.

## What is worth taking

1. **A memory budget as the single source of truth** for buffer, chunk and connection
   choices, with a hard tier cap for 1–2 GB devices. Aussie currently uses ExoPlayer
   defaults, which on a 2 GB Shield will either under-buffer a 60 Mbit/s remux or get
   killed if raised blindly.
2. **Chunked parallel range reads** rather than a single socket. This is the single
   biggest lever for high-bitrate debrid links on Wi-Fi.
3. **Measured per-CDN throughput** instead of assuming the provider is fast, and a 2×
   headroom rule with the cheapest-memory config that satisfies it.
4. **The 10% runtime sanity check** — cheap, catches wrong-title sources before the user
   watches 20 minutes of the wrong file.
5. **Removing in-app debrid is a legitimate architectural choice**: addons resolve
   server-side, the app only plays URLs. It cuts a large amount of key handling, cache
   checking and provider-specific code. Aussie has gone the other way; the report should
   compare both honestly.

Caveat: many of KE's constants are documented as inferred/tuned in the field, not derived
from a spec. Treat them as starting points to measure on the target Shield, not as truth.
