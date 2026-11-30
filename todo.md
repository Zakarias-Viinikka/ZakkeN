# TODO

## status

2026-11-04: preplan came back and was amended with the human's answers. Lives at ZakkeN/combining_connecting_template_with_cqrs_and_server.md. Started implementing: new `drift_guard_and_ops/` workspace at the repo root, first member `client/`, holding `ConnectionStatus`. Decisions made during the port are in `connecting_to_server_template/decisions_made_when_implementing_in_real_project.md`.

## immediate

## audit code and refactor

### cqrs and server audit findings (2026-10-31)

Three-pass audit by a separate AI, covering `web_interface/src/`, the drag black box, `yrs`, the builder and executor crates, `zakken_server`, `text_diff`, `smart_frac_index`, `love_letter`, and `client_table_blueprints`. Full findings in `2026_10_31_cqrs_and_server_audit_findings.md`.

Some fixes are required. The audit's suggested shortlist, in priority order:

1. `get_diff` loses text when a selection is replaced by text of a different length (third pass — not in any existing docs)
2. `Delete` combine position semantics are wrong (third pass — rare trigger, corrupting when it hits)
3. First-run server link never starting
4. Drag / stale `page.blocks`
5. `apply_blob` returning `changed = false` for non-open pages, so menu titles don't refresh
6. A failed transaction commit leaving the transaction open
7. A rejected letter permanently blocking the send queue

The list in the doc is longer. Nothing else acted on yet, and deliberately: the plan is to leave these bugs in place and write e2e tests for the user-visible entries, so that once the harness is set up, its first run failing on this list is proof the harness works. Non-testable entries get fixed later, on their own.

## server: edits that arrive for a block that's already deleted

If a client sends a love letter for a block the server has already seen
deleted, the edit currently gets dropped. Instead: hold it, and later
surface it to the user as "we synced this edit but its block was gone,
want to look?". Way down the line. Not started.

## planned

### Automated e2e testing from the template

The template (`connecting_to_server_template`) has a full state × action grid now — every sync mode, connection state, and verb combination has a defined behaviour. That grid should become automated tests, not just a manual hand-walk.

Shape: run the server, run the web app, click "Start tests" in the app, and let the tests drive the scenarios. Each row of the state table is a test case. Some are asserts against the visible state (border color, status line, panel readouts), some are assert-on-event (a popup appeared, a mode changed, an error is shown).

Then a shell script (or something similar) on the computer that runs the whole thing headlessly — start trunk serve, start the server, launch Playwright or similar, trigger the in-app test runner, wait, read the result, print pass/fail plus what went wrong for each failure.

Not started. Questions to work out later: where the test data lives, how tests reset between cases (reload? a reset endpoint on the fake server?), what "run the same tests on the real web_interface + zakken_server" looks like — presumably the same tests with different drivers, which is why the template has to have well-defined states in the first place.

### E2E web harness for web_interface + zakken_server

Playwright-based. Spawns a fresh test-mode server per test, drives the real Leptos client in Chromium with a websocket guard. Two independent browser processes act as the two clients — the mock client is dropped. Covers the small production changes to `zakken_server` and `web_interface` needed to make it testable. Once running, the harness is meant to fail on the user-visible entries from `2026_10_31_cqrs_and_server_audit_findings.md`, which is how we'll know the harness itself is working. Not started.

A smaller proof-of-shape exists at `rust_practice/e2e_template_for_web_with_server/` (2026-10-31). Three layers instead of two: a Rust `orchestrator` owns process lifecycle and spawns `pytest`; the `tester` (pytest + Playwright) only drives the browser; the `web_app` (Leptos) + `server` (axum) are under test. Working, with two passing tests. See its `STORED_AI_CONTEXT.md`.

### Android port of feel_labs

Mostly done. The cascade crate is `android_app/rapier2d_wrapper/`, with modes Fall, Spring and Ripple in types.rs, and the Kotlin side is `cascade/` (CascadeController, CascadeColumn, PageCascade). The lab's theme, popups, nav row, indent animation and delete ghosts all landed.

Left: drag-reorder. Nothing in `cascade/` handles dragging, and the app has no drag handle, so blocks only move by editing. The plan is in `zakken_spikes/messing_around/android_port_of_feel_labs.md`.

Visual effect labs: see writing_effects_lab.md and new_page_popup.md.

Cache and preload: see docs/cache_and_preload.md.

In the visual testing folder (`zakken_spikes/browser_ui_testing`):

I want to make a project that uses my zap egui project as a reference for how to do what I want.

Basically I want to create a demo for: "create a menu system for reversing a yrs action and displaying the change in the same way zapgui does"

## diff viewer component (web_diff_viewer)

A Leptos CSR port of zap's egui diff viewer, living at `~/ProgStuff/ZakkeN/web_diff_viewer/`. Standalone project, not part of ZakkeN; worked on as a reusable component. Eventually the reconcile UI in the web app could use it.

Built. Workspace with five crates: `block_text_diff` (pure logic), `block_diff_viewer_leptos` (the `DiffViewer` component + pure helpers; owns id-carrying props, frac assignment, and — via `drift_guard_and_ops/client::reconcile_planner` — sketch-to-letter build), `example_app` (trunk demo), `example_2` (prototype of the reconcile UI shell), `generate_love_letters` (pure sketch generator). The viewer's output is `ViewerOutput { kept_blocks, love_letters }`; when the caller passes a `server_page_boss`, love letters are real. Ported into cqrs's `/reconcile` page. Native tests via `c t` at workspace root. `c r` serves the demo.

See `web_diff_viewer/STORED_AI_CONTEXT.md` for the caller contract and
what the viewer does.

## export / import / wipe / adopt / reconcile

User-triggered sync recovery. Plan in
combining_connecting_template_with_cqrs_and_server.md.
Covers: hard-copy JSON for pages and backlinks, dataset generation
id in the server's Login reply, new request variants for wipe and
adopt, and a per-page reconcile flow. Web first; Android deferred
but kept compatible.

Partly done. The wipe request exists and works server-side: it
unregisters everyone, mints a new drift version with the caller's
drift_solution, and tells every other connected socket before
closing it. Reconcile is built end to end (2026-11-11): four new
requests, a fingerprint helper, a client-side planner, and a /reconcile
route that lets a lonewolf client merge local and server data page by
page before wiping itself and adopting the server's dataset. See
nov11.md for the reconcile_version and fingerprint decisions.

Export works but ships disabled pages and doesn't write
`is_main_menu_page`.

Import is waiting on export for `is_main_menu_page`, and hardcodes
every page as a main-menu page.

Also: import failure should end in lonewolf, not stay connected, and
tell the user to reconcile back. Why is in docs/sync_and_drift.md.

Still not built: adopt. Automatic wipe on
`drift_solution = WipeSelfAndAdoptServer` at login. The picker for
when drift_solution is absent. Adopt as a second bump source. An e2e
test for the diff-viewer path. A test that import and export hold up
with a lot of pages.

## yrs: hard copy primitive

BossOfYrs::from_hard_copy was the original name. It landed as
`freeze_doc(input: FreezeDocInput) -> BossOfYrs` in
`yrs/src/yrs_wrapper/freeze_doc_main/`, with
`freeze_doc_builder(boss) -> FreezeDocInput` for the read-back.
File order is the order; fracs come from the rebuilt doc. Tests in
`yrs/tests/freeze_doc_tests.rs`. Both client and server will use it
for the export / import / adopt / reconcile flow.

## mock client: deliberate editing

The mock client makes random destructive edits, so it can only test so
much before it corrupts the state it's testing against. It should
become a way to edit documents from the terminal deliberately instead.
Future work, not started.

## E2E android testing - done, ongoing

Built. See `e2e_android_tests/` and the "Build and test" section in
`docs/android.md`. Android AI runs the suite
itself, reads the terminal output, and fixes the app. Tests that fail
because the test is wrong get reported to the human - the AI doesn't
edit the test tree.

Two things still open in the harness:
- Screenshot/XML artifacts were removed for speed. If diagnosing a
  visual-only regression becomes hard, the artifact-writing code is
  still present in `support/runner.py` - just re-add the calls.
- The `CHECK_SYNC` backend assertion only fires in tests that call it.
  Consider adding it to more behavioral tests as they're written.

The original wish ("visual test system", "AI writes the tests") is what
exists now. Playwright-the-library is web-only; this is the Android
equivalent built from Appium + adb, not a port of Playwright itself.

## android: run on the PC

Build scripts (`smart_frac_index`, `yrs`, `love_letter`, `text_diff`, `client_table_blueprints`, `data_builder_for_operations_that_need_to_be_correct`, `server_link`, `z_db`, and `rapier2d_wrapper`) updated to build both `arm64-v8a` and `x86_64` via `cargo ndk`. `update.sh` copies both ABIs to `jniLibs/`. `build_and_install.sh` automatically targets a connected emulator if no physical phone is present. Detail in `TESTING_ON_PC.md` in the Android docs.

Status (2026-11-30): the emulator now exists and the app runs on it. AVD `e2e_x86` (`android-34;google_apis;x86_64`, serial `emulator-5554`, KVM works; the GTX 1070 driver is too old for Vulkan so rendering may be slow). The x86_64 libs load, with no UnsatisfiedLinkError, and the emulator completed register, login, get-all-pages and get-unsent-letters against a live server. `android_app/install_on_emulator.sh [--launch]` installs on the emulator only. Boot command and the rules for using it are in `TESTING_ON_PC.md`. Always pass `-s emulator-5554` to adb; the human's wireless phone may be attached and must not be touched. Still unverified on Android: `./gradlew :app:compileReleaseKotlin` (for the new release stub below), the JVM unit-test path, and anything beyond the connect/login/pull path.

A debug-only server URL override now exists so the emulator can reach a test server: `src/debug/.../sync/owner_of_interacting_with_server/ServerUrlOverride.kt` reads `/data/data/z.zndroid/files/server_url_override` (throws if it is not `ws://...`), `src/release/` has a stub returning null, and `Core.kt` uses `serverUrlOverride() ?: stored ?: mintServerUrl()`. Without it the app dials `BuildConfig.SERVER_URL_DEFAULT` (the PC's LAN IP from `local.properties`, port 3000), and the emulator once registered a user on the real dev server.

## clean up web_interface

Messy folder structure and bad organisation. Needs a pass.

## undo disabling a page

Not built. Disabling hides a page from the menu and there's no way to bring it back.

## pages inside pages

Not built. The special menu is meant to create a page inside a page, but the option is a stub in both web and Android. The design notes are in `GENERAL_TODO.md`.

## android: special menu

Special menu ported to Android (`MainPages/special_menu/`). Triggered by double-tap on ViewPage. Keyword search and "link to existing page" title search are implemented; links are inserted at cursor via `Cm.insertAtCursor`.

## android: double space opens the special menu

On Android the special menu opens on two spaces in a row, and pressing space again closes it. (Web uses z+space / space+z and esc or space again to close.) Not started.

## android: drop its own diff and use text_diff

Android's `computeDiff` in `PageSession.kt` exists only because `text_diff::getDiff` can return an Insert where a Replace is correct (audit list item 1). Android calls `getDiff` first, checks the result actually reproduces the new text, and rebuilds the diff in Kotlin only when it doesn't. Once `getDiff` is fixed, that check and the fallback both go and Android calls `text_diff.getDiff` like everything else. Can't be done before the fix — the fallback is what keeps Android correct today.

## server: test mode (roll-back-everything)

For e2e testing a client against a real server without touching real
server state. Idea: the server can be started in, or switched into, a
mode where it holds one long transaction open (or wraps the whole
session in one), accepts all the normal requests, and rolls the
transaction back at teardown. Same shape as the app's
`DbManager.beginExternalTransaction()` hook — every write the server
makes during the run ends up discarded at the end.

Not started. Details open: whether it's a startup flag, a request on
the wire, or both; how the rollback is triggered (a request, a signal,
a timeout, connection close); what happens to connected-but-untracked
clients while test mode is on.

Depends on: nothing yet, but the shape of "server-side transaction I
can hold open" is the same primitive the export/import/reconcile flow
needs, so worth designing both together when either lands.

- **db needs one owner.** Right now every caller reaches into the global `db_helper` functions directly. Nothing owns the db. Fix it with the owner+handle pattern from `coding_style.md`: a task owns it, callers get a handle.
- If I wipe server, then reset the web app. The server shouldn't give error "registered name already taken".
- If I have an empty web app, and another client pushes changes. It shouldn't give a "start over fresh" error.
- Planned e2e tests are in `complete_e2e/tests_to_write.md`.
- Update `connecting_to_server_template` to match the current vision. It should get rid of `ConnState` (or whatever the connection-status enum was called there).
- Update the py tester in `rust_practice/`. Probably move `zakken_spikes/py_lab` there too.

## adopt racing with concurrent edits

Adopt replaces the server's dataset with the caller's. Other clients
may be sending edits at the same moment. The queue is serialized, so
that's not the problem — the problem is that a queued edit can be
acked and then wiped by an adopt that runs after it.

Concrete case: client A sends an edit, the server accepts it and
acks it, A deletes its local pending row. Then client B adopts.
Adopt wipes every table and installs B's data. A's edit is gone from
the server, but A thinks it's synced. A reconnects, sees the drift
version changed, goes to lonewolf. The only lonewolf exit today is
wipe_local_and_pull_from_server, which throws away A's local data,
so A's edit is lost.

The other ordering is fine. If the adopt runs first, A's letter hits
the drift check and is refused with DriftVersionMismatch, so it never
gets acked. A keeps the edit in its queue.

The fix is A's side, not the server's. Once reconcile exists, A
reconnects and reconciles its pages against the new dataset, keeping
the edit. Until then, the first ordering is data loss.

Not urgent until adopt is built. Written down so the adopt plan
accounts for it.

## OfflineDeliberately — parked

New `ConnState` variant for "offline on purpose". Same as Offline from
the UI's point of view but the reconnect task skips it. Three pieces:

- Add the variant to `ConnectionStatus`.
- Add a guard in `should_i_reconnect` to treat it as "don't poll".
- Add a "go online" exit — either a matching method or a reload.

Won't persist across reload; a reload always re-enables reconnect.
Accepted because a real user going offline on purpose is rare enough
that a reload as the exit is fine. Test scenarios that need "offline"
should kill the server instead.

Not started. See `nov11.md` for the design note.

### Research known bugs from similar apps

Adjacent apps share the same fundamental problems — CRDT sync, offline editing, block-based editing, drag reorder, search, backlinks, import/export. Notion, Obsidian, Logseq, AnyType, Roam, and the various open-source CRDT projects all have public bug trackers, GitHub issues, and engineering post-mortems. Research the bugs and complaints that are architecturally relevant to this app, then write tests that reproduce the user action. If the test passes, the app handles it. If it fails, a real bug was found before a real user could hit it.

The goal isn't to fix every bug or to achieve coverage. It's to widen the categories of bug I know to look for. The audit list in `2026_10_31_cqrs_and_server_audit_findings.md` is a list of bugs I already know about; this is a strategy for finding the ones I don't.

Not started. Filter (relevance to my architecture) is the hard part, and the answer to "what's relevant" is a function of how well I understand my own code.

## E2E android alternative — design settled, harness not built yet

A second end-to-end suite mirroring `complete_e2e`, but with the client pair being web + android (android in a PC emulator) instead of web + web. Same scenarios, same assertions; `complete_e2e` is the reference for structure, `e2e_android_tests` for driving the app. Assumes the android build gets updated separately to support the emulator's ABI.

Status (2026-11-30): the preplan had no separate file; this section was the whole handoff. Full state, run commands and next steps live in `nov30_handoff_current.md`. Summary:

- Emulator done (see "android: run on the PC"). URL override implemented. No harness code written yet.
- Fork vs flag: recommended in-tree and opt-in, not a new directory. `complete_e2e/tester/support` and `e2e_android_tests/support` are both top-level packages named `support`, so they cannot be imported together, and the orchestrator runs one server per run and hard-codes `tester/`. Plan: `complete_e2e/tester/tests/test_008_android/` plus `support/android/` (a small copy of the Appium/adb pieces), with fixtures that skip when `ANDROID_SERIAL` is unset. Run with `ANDROID_SERIAL=emulator-5554 c r -- -k android`. The human has not explicitly confirmed this.
- Drivers: one pytest process and one thread. Playwright and Appium are both blocking, so steps run sequentially.
- Per-test Android lifecycle: wipe the server via the web client first (a live Android client that sees a wipe goes Lonewolf), then `pm clear`, write the override, `adb reverse` the test port, launch. Teardown deletes the override, removes the reverse and force-stops the app. The old external-transaction approach does not fit a shared wiped server.
- Test #1: web inserts three pages, Android launches clean, assert a new `registered_users` row, the three titles in the nav, no lonewolf banner, no GlobalPopup log lines. Test #2 (Android connected and empty, web pushes pages) targets the "start over fresh" bug listed under the server items above.
- Risks: silent fallback to the real dev server if the override fails, block text probably not in the accessibility tree (CM6 WebViews, so assert block content through the DB), and the Android send path, drift/reconcile and wipe are unverified.
