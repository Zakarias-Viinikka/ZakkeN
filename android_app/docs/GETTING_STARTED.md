# Getting started

You have zero context on this codebase. This file tells you which files matter for the task in front of you. Read only what you need.

## One paragraph

Android app for note-taking over yrs CRDT pages. Rust crates behind uniffi (SQLite mirror + yrs docs + websocket + diffing), Kotlin Compose UI on top. Local-first with server sync. Every block is a CodeMirror 6 editor in its own WebView today (2026-11-25).

## Read in this order

1. `AI_READ_THIS.md` — reference for the whole codebase. Skim. Come back to it as a lookup.
2. `MISSING_AND_STALE.md` — known gaps. Especially before touching migrations or sync. The two 2026-11-25 CM6 editor bugs are fixed (2026-11-30); the entry is kept for the shape of the failure. The `helol` entry is fixed (2026-12-01) by mirroring web's page input queue; see `../../../docs/typing_corruption.md`.
3. `INVENTED_ON_ANDROID.md` — every place Android intentionally differs from web. You will hit one of these and try to "fix" it otherwise.
4. `../../../docs/typing_corruption.md` — read before touching the editor input path. Fast typing used to corrupt block text; Android's fix is web's page input queue, mirrored file for file.
5. `E2E_ACTION_SYSTEM.md` — read before writing or debugging anything that drives the editor from a test.

## Task → relevant files

"Entry" = read these first. "Touch" = these need edits for that task area. "Careful" = there is a trap, see the referenced doc entry.

### Editor: typing, Enter/Backspace/arrow behavior, block text

Entry: `editor/PageSession.kt`, `MainPages/ViewPage/EditableBlock.kt`, `markdown_conversion/keys.kt`.

Touch: `markdown_conversion/keys.kt` (editing rules), `markdown_conversion/edit.kt` (`applyChanges`), `MainPages/ViewPage/EditableBlock.kt` (dispatch and `handleKeyIntent`).

Careful: `markdown_conversion/cm.kt` talks to JS. Only relevant if you're changing the bridge. It also carries the test-driving hooks (`userType`, `userKey`, `userClear`, `hasFocus`) used by `E2eActionRunner`; see `E2E_ACTION_SYSTEM.md`. `editor/PageBatcher.kt` is below everything; read it before touching a flush path. Diffs are produced by `text_diff.getDiff` directly (2026-11-30); a `getDiff` bug gets fixed in `text_diff`, not worked around here.

### Editor: markdown rendering, wikilinks, decorations

Entry: `assets/markdown_web_output/cm_bridge.js` (web-built, do not edit — copy from web), `assets/markdown_web_output/editor_host.html`.

Touch: `editor_host.html` only. The JS bridge is built by web and copied here by `update.sh` from `cqrs_state_synchronization/web_interface/markdown_web_output/cm_bridge.js`. Behavior changes go in `cqrs_state_synchronization/web_interface/markdown_js/src/editor.js`, then web's `rebuild_markdown.sh`, then `update.sh`; never edit this repo's copy.

Wikilink labels: a `[[PageNav|id]]` link draws the target page's title. The lookup is Android-side, in `EditableBlock.kt` (`getTitlesForPageIds` in `db/reads/Reads.kt`, `pageIdsInText` in `main_for_on_link_click/page_nav.kt`, pushed with `Cm.setTitles`). Web does the same in `markdown_conversion.rs`. See `INVENTED_ON_ANDROID.md` "PageNav links show the page title".

### Link clicks / page navigation from a wikilink

Entry: `markdown_conversion/main_for_on_link_click/core.kt` (`mainOnLinkClick`), `MainActivity.kt` (the `view_page` route wires `onOpenPage`).

Touch: `main_for_on_link_click/<command>.kt` for new commands; one line in `core.kt`'s `when`.

Careful: `page_nav.kt` is the only real command; the others are placeholders. See `INVENTED_ON_ANDROID.md`.

### Special menu (double-tap overlay)

Entry: `MainPages/special_menu/core.kt` (`SpecialMenu`, `interceptDoubleTap`), `LinkToExistingPage.kt`, `internally_shared.kt`.

Wiring: `MainPages/ViewPage/ViewPage.kt` (double-tap + overlay state), `EditableBlock.kt` (`onFocused` callback reports "this block is focused"). Insert uses `markdown_conversion/cm.kt::Cm.insertAtCursor`.

Careful: `searchPageTitles` in `db/reads/Reads.kt` uses FTS5 (`DbManager.searchFts5` over `fts5_every_block_in_existence`) for queries of three characters or more and a substring fallback below that; parity with web's `search.rs` landed 2026-11-25. `StorageInitializer` creates and rebuilds the index.

### Schema, migrations, table descriptors

Entry: `db/migrations/SchemaVersion.kt`, `db/schema/TableDescriptors.kt`, `schema_drift_detector/src/registry.rs`.

Touch: new `db/migrations/schemas/VersionN.kt` when adding a version; `SchemaVersion.kt` for the enum + bootstrap + `updateOnce`; `TableDescriptors.kt` for column readers.

Careful: the `schema_drift_detector` runs as `preBuild` and in `build_and_install.sh`. It compares Rust blueprints, `Version<N>.kt`, and `TableDescriptors.kt`. Break one, the build fails with a specific table/column name. Read `MISSING_AND_STALE.md` "backlinks CRDT table removed" before touching table sets. Never edit `TableDescriptors.kt` in isolation — the detector will catch the divergence.

### Sync: login, send, receive, apply, reconcile

Entry: `sync/owner_of_interacting_with_server/Core.kt`, `ConnState.kt`, `SendLoop.kt`, `ReceiveLoop.kt`, `ApplyLetter.kt`, `Reconcile.kt`, `Recovery.kt`, `SeenLetters.kt`, `SpontaneousInbox.kt`.

Touch: one file per behavior, mirroring web's `cqrs_state_synchronization/web_interface/src/owner_of_interacting_with_server/`.

Careful: `needsReconcile` is separate from `ConnState` and is loaded at startup before the socket. `syncMayRun()` is `ConnState.Connected && !needsReconcile`. Startup order is in `APP_STARTUP_AND_SYNC_BOOT.md`. See `MISSING_AND_STALE.md` for other sync gaps. Do not touch Rust crates from this folder — server protocol is shared.

### Sync recovery screen

Entry: `MainPages/RecoveryPage.kt`, `sync/owner_of_interacting_with_server/Recovery.kt`.

Careful: not covered by e2e. Fixing a recovery bug means testing it manually on the phone or through the debug command bus (`android.enter_lonewolf()`, then the recovery paths). The reachable banner logic is in `APP_STARTUP_AND_SYNC_BOOT.md`.

### Page lifecycle: create / rename / disable

Entry: `actions/PageActions.kt`, `actions/MoveBlock.kt`, `actions/Kick.kt`.

Touch: `PageActions.kt` for page-level actions. `executor/` mirrors the Rust builder and table writes — do not edit unless the builder changed.

Careful: `createNewPage` emits two love letters (CreateNewPage + EditBlock); web emits one. Known, not a bug.

### Nav / main menu

Entry: `MainActivity.kt` (routes), `MainPages/NavPage.kt`, `NavRow.kt`.

Careful: the eye button on a nav row triggers a 1.5s drop animation then `disablePage`. Not immediate. See `INVENTED_ON_ANDROID.md`.

### DB reads

Entry: `db/reads/Reads.kt`.

Touch: add a function here, use `ColumnDescriptor` unwrap through `colOf`. Never read columns by position in new code (there are existing positional reads; see `MISSING_AND_STALE.md`).

### Theme / colors

Entry: `ui/theme/Theme.kt`, `FeelColors.kt`.

Careful: always dark currently. `LocalFeelColors.current` is the palette. `LocalReducedMotion.current` gates animation plays. Do not use Material colors directly in new UI — use `LocalFeelColors`.

### Build / native libs / update.sh

Entry: `build_and_install.sh`, `update.sh`, `../build_all_android.sh`.

Careful: `update.sh` overwrites generated Kotlin under `rustlib/`, `com/z_db/` and `uniffi/`, and copies the CM6 bundle into `assets/markdown_web_output/`. Never edit any of those directly. It copies `.so` files for both `arm64-v8a` and `x86_64`. Rust crates are outside this repo; build them separately. See `OUTSIDE_ANDROID_APP.md`.

### Dev tools / tests

Entry: `Tests/DevToolsPage.kt`, `Tests/DevCheckRegistry.kt`, `Tests/OpsChecks.kt`.

Careful: `./gradlew test` hangs on this PC — the JVM host tests need x86_64 libs that this project does not ship. Use `./gradlew :app:compileDebugKotlin` for compile-only checks and `./build_and_install.sh` for the real gate. See `TESTING_ON_PC.md`.

### E2E: driving the app from a test

Entry: `E2E_ACTION_SYSTEM.md`, `../../android_e2e/tester/support/android/app.py`, `../../android_e2e/tester/tests/test_008_typing_matrix.py`.

Careful: run the live suite with `cd ../../android_e2e && ./local_cargo.sh run`; `run-ui-tests.sh` only runs the old Appium suite under `manual_tests/`. Anything about typing, Enter, Backspace, delete or move goes through `run_steps`, never raw `adb shell input text`, because one broadcast costs 100-200 ms and two edits have to land inside one 500 ms batcher window. The editor tests fail today on the fast-typing corruption; that is a real bug, not a broken test.

### Lab (experimental)

Entry: `lab/`, `android_labs/` (outside this repo). Not mounted in the app. See `AI_LAB_RULE.md`.

## Conventions

- Errors carry three fields (what went wrong, method, file). Popups go through `GlobalPopupManager.showError`. Never swallow silently.
- Every commit that changes a schema bumps a version — no in-place column edits.
- `WriteLock` is not re-entrant. Do not take it inside a section that already holds it.
- Actions take `WriteLock` then one `DbManager.withTransaction`, nothing else.
- Read the file before editing. Verify what is there — do not guess at anchors.

## Editor: state as of 2026-12-01

Fast typing no longer corrupts block text. The cause was two owners of the
same text (the CM6 document and Kotlin's shadow); the fix is web's page
input queue, mirrored file for file in `complex_state/page_input_queue/`
and `page_input_executor/`, with one owner: CM6. Before touching
`EditableBlock` or `PageSession`'s input path, read
`../../../docs/typing_corruption.md` and the "Editor text has one owner"
entry in `INVENTED_ON_ANDROID.md`. The temporary `E2EChanges` log lines in
those files are read by `test_008`'s failure output and stay until the
investigation is fully closed.

Driving the editor from an e2e test goes through `E2E_ACTION_SYSTEM.md`,
not raw adb commands: per-broadcast latency (~100-200 ms) cannot make two
edits land in one 500 ms batcher window.

## Editor: state as of 2026-11-30

The two device bugs found on 2026-11-25 are fixed:
- "save failed couldn't remove 3 items from an array" during a merge. Cause was `PageSession.onBackspaceAtStart` computing the diff after mutating the row's shadow text (`computeDiff(combined, combined)` = `NoDiff`), not `combineGetdiffResults`.
- Caret flash after a split. Cause was `webView.requestFocus()` before `Cm.setSelection`; reordered.

Both fixes are compile-verified and app-launch healthy on the emulator. The first device walk of those actions happened 2026-12-01 through the action system: typing and splitting are covered by `test_008`, which fails on the fast-typing corruption described above; backspace merge, multi-line paste and page rename are still unwalked.

New in this session: pen button + Rename dialog on nav rows, Import/Export page, `NeedsReconcile` gate alongside `ConnState`, `launch_emulator.sh`.

Not built: drag-reorder (web's `bbox_drag_reorder_container` has no Android equivalent; blocks sit in normal document flow and reorder only through Up/Down in the block menu).
