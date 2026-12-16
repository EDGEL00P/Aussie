/**
 * aussie-gate — deterministic enforcement of the Boundaries in AGENTS.md.
 *
 * Decision ladder (evaluated in order, cheapest first):
 *   ALLOW  in-scope, routine edits                      (no rule matches)
 *   NUDGE  2+ edits outside the session's working area  (deny once; a retry is allowed)
 *   BLOCK  AGENTS.md "Never" rules                      (deny with the rule quoted)
 *   HOLD   AGENTS.md "Ask first" rules                  (static rules in opencode.jsonc)
 *
 * Static HOLD rules live in opencode.jsonc; this plugin adds the content-aware
 * checks (test weakening, hex colours, secrets, new XML layouts) and the drift
 * nudge that path rules cannot express.
 *
 * Escape hatch: set AUSSIE_GATE=off to disable enforcement (auditing stays on).
 * Every check is fail-open on internal errors: a gate bug must never wedge the
 * session. Configured `deny` rules in opencode.jsonc are final and are NOT the
 * mechanism here — this hook only escalates `allow`/`ask` decisions.
 *
 * Enforcement point: permission "evaluate" runs after configured rules and
 * before the action executes. Tool input arrives via event.metadata when the
 * harness provides it, otherwise via the execute.before probe (pending map).
 */

import { appendFileSync, existsSync, mkdirSync } from "node:fs"

interface Verdict {
  rule: string
  effect: "deny" | "ask"
  message: string
}

interface EditIntent {
  path: string
  added: string
  removed: string
  /** false only when we positively know the file is new on disk */
  isNew: boolean
}

const AUDIT_DIR = ".opencode/state"
const AUDIT_FILE = AUDIT_DIR + "/gate-audit.jsonl"

const enabled = process.env.AUSSIE_GATE !== "off"

/** ---- path helpers (Windows-safe: always compare on lowercased /-separated) ---- */

function norm(p: string): string {
  return String(p).replace(/\\/g, "/").toLowerCase()
}

function isTestPath(p: string): boolean {
  const n = norm(p)
  return n.startsWith("app/src/test/") || n.includes("/app/src/test/") || /(^|\/)[^/]+\.test\.kt$/.test(n) || /(^|\/)[^/]+tests?\.kt$/.test(n)
}

function isKotlin(p: string): boolean {
  return norm(p).endsWith(".kt")
}

function isLayoutXml(p: string): boolean {
  const n = norm(p)
  return n.includes("/res/layout/") && n.endsWith(".xml")
}

function isThemeFile(p: string): boolean {
  const n = norm(p)
  return n.endsWith("/theme.kt") || n.endsWith("/webui.kt")
}

function fileName(p: string): string {
  const n = norm(p)
  return n.slice(Math.max(n.lastIndexOf("/"), n.lastIndexOf("\\")) + 1)
}

/**
 * Working area for drift tracking: the kotlin package (data/ui/...) or the
 * first path segment for everything else.
 */
function areaOf(p: string): string {
  const n = norm(p)
  const test = n.match(/app\/src\/(test|androidTest)\//)
  if (test) return "tests"
  const pkg = n.match(/com\/aussie\/tv\/(data|ui|service|screensaver)\//)
  if (pkg) return "src/" + pkg[1]
  const res = n.match(/app\/src\/main\/res\//)
  if (res) return "res"
  const seg = n.split("/").filter(Boolean)
  return seg.length > 1 ? seg[0] + "/" + seg[1] : (seg[0] ?? "?")
}

/** ---- content rules ---- */

/** Compose ARGB (0xFF112233 / 0xff112233) and web-style (#RRGGBB / #RRGGBBAA) hex colours */
const HEX = /#[0-9a-fA-F]{6}\b|#[0-9a-fA-F]{8}\b|\b0x[0-9a-fA-F]{8}\b/

const SECRET_PATTERNS: RegExp[] = [
  /sk-[A-Za-z0-9_-]{20,}/, // generic sk- style keys
  /AKIA[0-9A-Z]{16}/, // AWS access key id
  /ghp_[A-Za-z0-9]{25,}/, // GitHub PAT
  /github_pat_[A-Za-z0-9_]{20,}/,
  /xox[baprs]-[A-Za-z0-9-]{10,}/, // Slack token
  /ey[A-Za-z0-9_-]{8,}\.[A-Za-z0-9_-]{8,}\./, // JWT
]

const SECRET_ASSIGN =
  /\b(api[_-]?key|apikey|secret|token|password|passwd|pwd|credential)\b["']?\s*[:=]\s*["']([^"']{16,})["']/i

const PLACEHOLDER = /test|fake|dummy|example|sample|placeholder|xxxxx|\$\{|\$\(|changeme|redacted/i

/** dotted lowercase identifiers are pref-key style constants, not secrets */
const DOTTED_ID = /^[a-z][a-z0-9._-]*$/

function findSecret(text: string): string | undefined {
  if (!text) return undefined
  for (const re of SECRET_PATTERNS) {
    const m = text.match(re)
    if (m && !PLACEHOLDER.test(m[0])) return "hardcoded credential literal"
  }
  const m = text.match(SECRET_ASSIGN)
  if (m && !PLACEHOLDER.test(m[2]) && !(DOTTED_ID.test(m[2]) && m[2].includes(".")))
    return `hardcoded ${m[1].toLowerCase()} assignment`
  return undefined
}

function countMatches(text: string, re: RegExp): number {
  if (!text) return 0
  const m = text.match(new RegExp(re.source, re.flags.includes("g") ? re.flags : re.flags + "g"))
  return m ? m.length : 0
}

const ASSERT_CALL = /\b(assert(Equals|True|False|Null|NotNull|NotEquals|Throws|Same|NotSame|ArrayEquals|IterableEquals)|fail|check)\s*[(<]/
const ANNOTATION_TEST = /@Test\b/
const ANNOTATION_SKIP = /@(Ignore|Disabled)\b/

/** Content-aware checks on a proposed edit. First hit wins. */
function checkEdit(intent: EditIntent): Verdict | undefined {
  const p = intent.path

  // Never: disable cleartext HTTP (many IPTV panels serve HTTP only)
  if (/androidmanifest\.xml$/.test(norm(p)) && /usesCleartextTraffic\s*=\s*"false"|usesCleartextTraffic="false"/.test(intent.added)) {
    return {
      rule: "never.cleartext",
      effect: "deny",
      message:
        'AGENTS.md (Never): do not disable cleartext HTTP. Many IPTV panels serve HTTP only; android:usesCleartextTraffic must stay enabled.',
    }
  }

  // Never: add an XML layout (editing the surviving live_preview_player.xml is fine)
  if (isLayoutXml(p) && intent.isNew) {
    return {
      rule: "never.xml-layout",
      effect: "deny",
      message:
        "AGENTS.md (Never): do not add an XML layout. New UI is Compose; the only XML layout is res/layout/live_preview_player.xml.",
    }
  }

  // Never: weaken or delete a test assertion to make a test pass
  if (isTestPath(p)) {
    const removedAsserts =
      countMatches(intent.removed, ASSERT_CALL) + countMatches(intent.removed, ANNOTATION_TEST)
    const addedAsserts =
      countMatches(intent.added, ASSERT_CALL) + countMatches(intent.added, ANNOTATION_TEST)
    const addedSkip = countMatches(intent.added, ANNOTATION_SKIP)
    if (addedSkip > 0 || removedAsserts > addedAsserts) {
      return {
        rule: "never.test-weakening",
        effect: "deny",
        message:
          "AGENTS.md (Never): never weaken or delete a test assertion to make a test pass. Fix the code under test instead. If this task genuinely requires removing this test code, repeat the exact same edit once more and the gate will let it through (it stays flagged in the audit log for human review).",
      }
    }
  }

  // Never: hex colour outside Theme.kt / WebUi.kt (enforced on Kotlin; resource
  // files are audited but not blocked — resource palettes are maintained by hand)
  if (isKotlin(p) && !isThemeFile(p) && HEX.test(intent.added)) {
    return {
      rule: "never.hex",
      effect: "deny",
      message:
        "AGENTS.md (Never): no hex colour codes outside ui/Theme.kt and data/WebUi.kt. Use the MaterialTheme tokens / DesignPalette instead.",
    }
  }

  // Never: a key, token or password in source, a log line or a test
  const secret = findSecret(intent.added)
  if (secret) {
    return {
      rule: "never.secrets",
      effect: "deny",
      message: `AGENTS.md (Never): ${secret}. Keys are user-supplied and stay in private prefs (SecurePrefs/SettingsStore), never in source, logs or tests.`,
    }
  }

  // Never: turn off lint { abortOnError = true }
  if (/(^|\/)app\/build\.gradle\.kts$/.test(norm(p)) && /abortOnError\s*=\s*false/.test(intent.added)) {
    return {
      rule: "never.lint-gate",
      effect: "deny",
      message: "AGENTS.md (Never): do not turn off lint { abortOnError = true }. Fix the lint error instead.",
    }
  }

  return undefined
}

/** ---- session state: deny-once ledger + drift tracker ---- */

const attempted = new Map<string, Set<string>>()
const drift = new Map<string, { baseline: string[]; stray: number; nudgedPaths: Set<string> }>()

function onceKey(sessionID: string, rule: string, path: string): string {
  return sessionID + "|" + rule + "|" + norm(path)
}

function alreadyAttempted(sessionID: string, rule: string, path: string): boolean {
  const s = attempted.get(sessionID)
  return s ? s.has(onceKey(sessionID, rule, path)) : false
}

function markAttempted(sessionID: string, rule: string, path: string): void {
  let s = attempted.get(sessionID)
  if (!s) {
    s = new Set()
    attempted.set(sessionID, s)
  }
  s.add(onceKey(sessionID, rule, path))
}

function checkDrift(sessionID: string, path: string): Verdict | undefined {
  let d = drift.get(sessionID)
  if (!d) {
    d = { baseline: [], stray: 0, nudgedPaths: new Set() }
    drift.set(sessionID, d)
  }
  const area = areaOf(path)
  // Baseline = the areas of this session's first two edits (duplicates kept,
  // so one strong area wins). After that, any new area gets one grace edit;
  // a second consecutive one is a nudge.
  if (d.baseline.length < 2) {
    d.baseline.push(area)
    return undefined
  }
  if (d.baseline.includes(area)) {
    d.stray = 0
    return undefined
  }
  d.stray += 1
  if (d.stray < 2) return undefined
  d.stray = 0
  if (d.nudgedPaths.has(norm(path))) return undefined // retry after a nudge: allowed
  d.nudgedPaths.add(norm(path))
  return {
    rule: "nudge.scope-drift",
    effect: "deny",
    message: `Scope nudge: this session started in ${[...new Set(d.baseline)].join(", ")}, but this edit targets ${area}. AGENTS.md guidance is one session, one task. If this file genuinely belongs to the assigned task, repeat the exact same edit once more and the gate will allow it.`,
  }
}

/** ---- audit log ---- */

function audit(ctx: any, entry: Record<string, unknown>): void {
  try {
    const dir = (ctx?.location?.directory ?? process.cwd()).replace(/\\/g, "/")
    mkdirSync(dir + "/" + AUDIT_DIR, { recursive: true })
    appendFileSync(dir + "/" + AUDIT_FILE, JSON.stringify({ ts: new Date().toISOString(), ...entry }) + "\n")
  } catch {
    /* auditing must never break the session */
  }
}

/** ---- tool input extraction (metadata first, execute.before fallback) ---- */

function intentFromMetadata(action: string, resources: readonly string[], metadata: any): EditIntent | undefined {
  if (action !== "edit" || resources.length === 0) return undefined
  const cand = metadata?.tool_input ?? metadata?.input ?? metadata?.tool ?? metadata
  if (!cand || typeof cand !== "object") return undefined
  const hasEditFields = Object.keys(cand).some((k) =>
    /^(file_?path|path|old_?string|new_?string|content|diff|exists)$/i.test(k),
  )
  // e.g. { files: [...] } carries no diff — fall back to the execute.before probe
  if (!hasEditFields) return undefined
  const path = cand.file_path ?? cand.filePath ?? cand.path ?? resources[0]
  const added = cand.newString ?? cand.new_string ?? cand.content ?? cand.diff ?? ""
  const removed = cand.oldString ?? cand.old_string ?? ""
  if (typeof path !== "string") return undefined
  return { path, added: String(added), removed: String(removed), isNew: cand.exists === false }
}

/** pending intents recorded by tool.execute.before, keyed by normalized path */
const pending = new Map<string, EditIntent>()

function pendKeys(ctx: any, p: string): string[] {
  const n = norm(p)
  const keys = [n]
  try {
    const dir = norm(ctx?.location?.directory ?? "")
    if (dir && n.startsWith(dir + "/")) keys.push(n.slice(dir.length + 1))
  } catch {
    /* location unknown → absolute key only */
  }
  return keys
}

function intentFromExecuteBefore(tool: string, input: any): EditIntent | undefined {
  if (!input) return undefined
  const path = input.file_path ?? input.filePath ?? input.path
  if (typeof path !== "string") return undefined
  const added = input.newString ?? input.new_string ?? input.content ?? ""
  const removed = input.oldString ?? input.old_string ?? ""
  const knownNew = input.exists === false
  return { path, added: String(added), removed: String(removed), isNew: knownNew }
}

function existsOnDisk(ctx: any, p: string): boolean {
  try {
    const base = ctx?.location?.directory ?? process.cwd()
    const n = norm(p)
    const abs = n.match(/^[a-z]:\//) ? p : base.replace(/\\/g, "/") + "/" + n
    return existsSync(abs)
  } catch {
    return true // unknown → assume existing, never false-positives on layout rule
  }
}

/** ---- plugin ---- */

export default {
  id: "aussie-gate",
  async setup(ctx: any) {
    audit(ctx, { kind: "startup", enabled })

    // Probe tool input so content checks have the diff even if metadata omits it.
    await ctx.tool.hook("execute.before", (event: any) => {
      try {
        const intent = intentFromExecuteBefore(event.tool, event.input)
        if (intent) {
          for (const k of pendKeys(ctx, intent.path)) pending.set(k, intent)
          audit(ctx, { kind: "tool.before", tool: event.tool, path: intent.path })
        }
      } catch (e) {
        audit(ctx, { kind: "error", where: "tool.before", error: String(e) })
      }
    })

    await ctx.permission.hook("evaluate", (event: any) => {
      try {
        audit(ctx, {
          kind: "evaluate",
          sessionID: event.sessionID,
          action: event.action,
          resources: event.resources,
          effect: event.effect,
          hasMeta: !!event.metadata,
          metaKeys: event.metadata ? Object.keys(event.metadata) : [],
        })

        if (!enabled) return
        if (event.effect === "deny") return // configured deny is already final

        const sessionID = event.sessionID ?? "?"

        if (event.action === "edit") {
          for (const res of event.resources as readonly string[]) {
            const intent =
              intentFromMetadata(event.action, event.resources, event.metadata) ??
              pendKeys(ctx, res).map((k) => pending.get(k)).find(Boolean)
            if (!intent) {
              audit(ctx, { kind: "no-intent", sessionID, resource: res })
              continue
            }
            if (!intent.isNew) intent.isNew = !existsOnDisk(ctx, intent.path)
            const verdict = checkEdit(intent)
            if (verdict) {
              if (alreadyAttempted(sessionID, verdict.rule, intent.path)) {
                audit(ctx, { kind: "verdict", rule: verdict.rule, resource: intent.path, effect: "allow(retry)" })
                continue
              }
              markAttempted(sessionID, verdict.rule, intent.path)
              event.effect = verdict.effect
              event.message = verdict.message
              audit(ctx, { kind: "verdict", rule: verdict.rule, resource: intent.path, effect: verdict.effect })
              return
            }
            const nudge = checkDrift(sessionID, intent.path)
            if (nudge) {
              event.effect = nudge.effect
              event.message = nudge.message
              audit(ctx, { kind: "verdict", rule: nudge.rule, resource: intent.path, effect: nudge.effect })
              return
            }
            audit(ctx, { kind: "verdict", rule: "allow", resource: intent.path, effect: "allow" })
          }
        }
      } catch (e) {
        audit(ctx, { kind: "error", where: "evaluate", error: String(e) })
      }
    })

    return () => pending.clear()
  },
}

/** Exported for the standalone selftest (.opencode/state/gate.selftest.mjs); unused by OpenCode. */
export { checkEdit, checkDrift, findSecret, areaOf, isTestPath, isLayoutXml, resetSessionState }

function resetSessionState(): void {
  attempted.clear()
  drift.clear()
}
