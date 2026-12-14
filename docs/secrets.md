# Secrets

Every key in AUSSIE is the viewer's own. None ships with the app. This page says where each one
lives, what protects it, and what must never carry it out of the device.

The code is in `data/SettingsStore.kt`, `data/SecurePrefs.kt`, `data/CrashNote.kt`,
`data/TubeSession.kt`, `data/SetupServer.kt` and `data/RemoteServer.kt`.

## Where each key lives

All of them are fields on `Prefs` in `data/SettingsStore.kt`, written to `SharedPreferences("aussie")`
with `MODE_PRIVATE`. That folder is private to the app on a non-rooted device. It is **not**
encrypted.

| What | Pref key | `Prefs` field |
|---|---|---|
| Real-Debrid | `rd` | `rdKey` |
| TorBox | `tb` | `tbKey` |
| Premiumize | `pm` | `pmKey` |
| TMDB v3 key | `tmdb` | `tmdbKey` |
| TMDB v4 token | `tmdbToken` | `tmdbToken` |
| fanart.tv | `fanart` | `fanartKey` |
| TheTVDB | `tvdb` | `tvdbKey` |
| Trakt client id, secret, tokens | `traktId`, `traktSecret`, `traktToken`, `traktRefresh` | `trakt*` |
| Simkl id and tokens | `simklId`, `simklToken`, `simklRefresh` | `simkl*` |
| Xtream host, user, password | `xthost`, `xtuser`, `xtpass` | `xtream*` |
| Stalker portal and MAC | `stalkerUrl`, `stalkerMac` | `stalker*` |
| M3U playlist URL | `m3u` | `m3uUrl` |
| Prowlarr address and key | `prowlarrUrl`, `prowlarrKey` | `prowlarr*` |
| LLM key | `llmKey`, `gemini`, `openrouter` | `llmKey`, `geminiKey`, `openRouterKey` |
| Poster and list keys | `rpdb`, `topposters`, `mdblist`, `publicmetadb`, `fastcrw` | `*Key` |
| Update file address | `updateUrl` | `updateUrl` |

Three more live outside `Prefs`:

| What | Where |
|---|---|
| YouTube refresh token | `SharedPreferences("aussie_tube")`, key `refresh_token_enc` (encrypted) or `refresh_token` (old plain value, migrated on read) |
| Phone remote PIN | In memory in `RemoteServer`, made per start by `RemoteServer.newPin()` |
| Phone pages session | In memory in `RemoteServer`; lasts until the server stops |

**A URL is a secret too.** An Xtream playlist URL carries the username and password, a Stalker URL
carries the MAC, and many M3U and EPG addresses embed a token. Treat every stream and playlist URL
as a key.

## What `SecurePrefs` protects

`data/SecurePrefs.kt` encrypts one string with AES-256/GCM through the Android Keystore:

- alias `aussie_tube_tokens`, 256-bit key, GCM, 12-byte IV, 128-bit tag.
- The stored value is `v1:` plus Base64 of IV and ciphertext.
- **Only the YouTube refresh token uses it.** `TubeSession` calls `encrypt` on the way in and
  `decrypt` on the way out. Every other key in the table above is stored as plain text.

Its behaviour is built for a television that gets updated:

- `encrypt` returns `null` if the Keystore fails, and `TubeSession` then stores the plain value
  under `refresh_token` rather than losing the sign-in.
- `decrypt` returns a value that has no `v1:` prefix unchanged, so an old plain token still works
  while it is migrated.
- If the Keystore alias is invalidated (an OS update can do this), `encrypt` deletes the alias and
  retries once.
- If a ciphertext cannot be decrypted, `TubeSession` removes it and the viewer signs in again,
  instead of reporting a false session.

What it does not do: it does not protect a key from code running inside the app, and it does not
cover any key except the YouTube refresh token.

## What `CrashNote` protects

`data/CrashNote.kt` installs the default uncaught-exception handler. It writes the **root cause**,
first 24 lines of the stack trace, to `SharedPreferences("aussie_crash_note")`, so a crash on the
Shield can be read in **Options → About** without ADB.

Before it writes, `redact` applies three rules:

| Pattern | Becomes |
|---|---|
| Any `scheme://...` URL | `<url>` |
| JSON `"token"`, `"api_key"`, `"password"`, `"pass"`, `"secret"`, `"auth"`, `"authorization"`, any key that ends in one of them (`"access_token"`, `"client_secret"`, `"x-api-key"`), and the short pref keys `"xtpass"`, `"stalkerMac"`, `"rd"`, `"tb"`, `"pm"` | `"<redacted>"` |
| `name: value` or `name=value` with one of those names, with an optional `Bearer `, `Basic ` or `Token ` prefix | `name=<redacted>` |

That is the reason a crash in a playlist read does not show the playlist address. The note keeps the
outer exception as well as the root cause, so the AUSSIE call site is not lost. **Options → About →
Last crash report** shows the whole note and offers **Clear report**.

**Its limit:** a bare secret with no `name=` or `name:` in front of it is not caught. A token on its
own line survives redaction. Read a crash note before you paste it anywhere.

## What a backup carries

`data/BackupStore.kt` writes `Download/AUSSIE/aussie-backup-<stamp>.json` through
`ConfigImport.toJson(prefs, includeSecrets = false)`. That call removes every key in
`ConfigImport.SECRET_KEYS`: all API keys and sign-in tokens, the Xtream, Stalker, M3U and EPG
addresses, the stream-source, LLM, Prowlarr and update addresses, and the exact coordinates.

So a backup carries the theme, the playback and guide preferences, and the profiles, and never a
key. `SettingsAndSecretsTest.backupExportStripsAllKeysCredentialUrlsAndCoordinates` fails when a
key is added to the list and still reaches the export. After a reinstall on API 30+, Android hides
the earlier install's files from the app, so **Restore backup** opens the document picker and the
viewer grants read access to the file instead.

## The phone pages

- **Setup page** (`data/SetupServer.kt`): a secret field is an `<input type="password">` with an eye
  toggle. A field that is already saved never renders the stored value; its placeholder says
  "Saved on TV - enter new value to replace". A clear request empties the pref, and the page shows
  nothing of the old value.
- **Remote page** (`data/RemoteServer.kt`): the PIN is shown on the TV and compared with
  `MessageDigest.isEqual`. Six wrong attempts lock the page for 30 seconds. A locked request
  answers `locked`; a wrong PIN answers `bad pin`.
- Both pages are served over **cleartext HTTP** on the local network, because many panels and phones
  need it. The PIN is the only guard, so keep both pages on a trusted Wi-Fi network.

## Never

- **Never log a key, a token, a full URL, or a request header.** The app has 11 `Log.` calls; none
  names a key, URL or token. Keep it that way.
- **Never put a real key in a test.** Fake values only, and make them look fake:
  `WebServersTest` uses `SECRET_TMDB_VALUE_12345` to prove the setup page never renders it.
- **Never put a key in a screenshot.** Before you capture: hide Options and the setup page, the About
  crash note, the phone pages, and any stream URL or error text on screen.
- **Never commit a log or a crash note.** `build-out.txt` and the other `build-*.txt` files in the
  root are logs. They are untracked and ignored now, and the files stay on disk. Older copies stay
  in git history, so a key pasted into one before commit `62966bf` is still findable. Keep new
  logs out of a commit.
- **Never hardcode a key**, in the app, a default, a comment or a script.

## Adding a new key

1. Add the field to `Prefs`, then to `load()` and to the `update()` writer in `SettingsStore.kt`, with
   the same short name the setup form uses.
2. Add the field to `data/SetupServer.kt` with `secret = true`, so it is masked and never echoed.
3. If the value is long-lived and the platform allows, consider `SecurePrefs`, with a migration path
   like `TubeSession` has.
4. If the key ends up in a URL, do not log that URL.
5. Write the test with a fake value, and assert the value does not reach the page, the log or the
   crash note.
6. Add its JSON key to `ConfigImport.SECRET_KEYS` in `data/ConfigImport.kt`, or the public backup
   in `Download/AUSSIE` will carry it.

The rules that apply to all code are in `STYLE.md`; the ones about the phone pages are in
`ARCHITECTURE.md`.

## Read next

- [STYLE.md](../STYLE.md) for the general code rules
- [ARCHITECTURE.md](../ARCHITECTURE.md) for the phone pages
- [playback.md](playback.md) for why a stream URL is a secret
