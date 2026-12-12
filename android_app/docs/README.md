# Android app documentation

Start with `AI_READ_THIS.md`. Everything else is grouped by purpose below. This folder is a set of living documents, not a manual; if the code contradicts a doc, the code is true.

## Onboarding, read first

- **GETTING_STARTED.md** — 0-context entry point. Task-to-files map ("I want to work on X, these files matter"). Read this if you know what you want to do but not where it lives.
- **AI_READ_THIS.md** — primary reference. What the code is, where things live, the rules. Read this once fully; then use it as lookup.
- **AI_LAB_RULE.md** — how the experimental lab (`z.zndroid.lab`) is allowed to relate to production code.

## Reference

- **APP_STARTUP_AND_SYNC_BOOT.md** — the one coroutine that gates everything at launch: db init, session id, the `needs_reconcile` gate, and how the server URL is chosen. Read before touching startup or sync.
- **E2E_ACTION_SYSTEM.md** — the debug command bus's script runner: one broadcast runs a whole list of editor actions with in-app pacing, so a test can put two edits inside one batcher window. Read before writing or debugging anything that drives the editor from a test.
- **INVENTED_ON_ANDROID.md** — every place Android does something the web side does not, or does it differently, with the reason and a pointer to the equivalent. If you design something without a web reference, add an entry here.
- **MISSING_AND_STALE.md** — known gaps, known stale entries, and a trailing audit log of what has been checked against the code. Entries are snapshots; re-verify against the tree before acting on any entry. Start with "2026-12-01 action system: open items" and the `helol` entry.
- **SHARED_MEMORY.md** — the shared understanding of the yrs CRDT layer, including gotchas both web and Android rely on.
- **OUTSIDE_ANDROID_APP.md** — what lives outside this repo (Rust crates, web) and must not be edited from here.

## How-to

- **TESTING_ON_PC.md** — how to get the app running on the emulator, what blocks `./gradlew test`, and the emulator setup for the cross-client e2e.

## Design

- **UX_INTENT.md** — interaction rules (Enter, Backspace, arrows, delete, selection) that the editor implements, and why.
- **CASCADE_AND_SCROLL.md** — how a page's blocks are laid out: normal document flow in the shared host WebView, top-down editor building, and scrolling to a block. Invisible in the UI, so not discoverable by looking. (Name kept from the physics engine it used to describe; that engine was removed 2026-12-12.)
- **LAB_WISHES.md** — specs for lab experiments that may or may not reach production.

## Historical, do not follow instructions as if current

- **IMPLEMENTATION_PLAN.md** — an old plan. Its body still tells an AI to request approvals up front and never ask the human, which contradicts how this project actually works. Kept for history only.

## Files that are not docs

- `FORME.txt` — dev Logcat filter. Not part of the doc set. `tag:GlobalPopup`
  has no level on purpose: an info popup fails an e2e step just as an error
  one does. `tag:E2EChanges` is the editor's temporary instrumentation.

## Adding a doc

- Describes what the code is right now → Reference.
- How to do a task → How-to.
- Intent or reasoning → Design.
- Superseded → Historical.
- Cross-cutting rule the AI must follow → add it to `AI_READ_THIS.md` or `AI_LAB_RULE.md`; do not create a new top-level doc.
