# Invented on Android

Things Android does that have no Rust or web counterpart yet, or where the
Android answer is different from web for a phone-shaped reason. Each entry
says what Android does and where the equivalent should eventually live, so
it can be checked once the web side catches up.

When you design something without a reference, add an entry here.

---

### Parallel Column Schema Descriptors & Type Canary Tests

Android: `z.zndroid.db.schema` holds `ColumnDescriptor<T>` objects per table (name, typeName, unwrap(Col) -> T), a substitute for Rust's generic `SchemaColumn<T>`. Every read in `db/reads` goes through these descriptors. (`SchemaCanaryTest` and `ExpectedSchema` are gone; the host-side `schema_drift_detector` replaced them.) Positional column indexes still exist in StorageAccess, MigrationManager, DbManager, InspectTable and some tests (2026-11-13; see MISSING_AND_STALE.md).

Reference location: `client_table_blueprints` in Rust.

To verify: Compare `ColumnDescriptor` field types against the generic `SchemaColumn<T>` definitions in the Rust schema crate; `schema_drift_detector` does this on every build.

---

### In-Memory Transaction Log Buffer & Rollback Flush

Android: `DbTransactionElement` maintains a coroutine-context in-memory log buffer (`logBuffer`). Logs emitted via `Logger` during an active transaction are appended to `logBuffer`. On commit, `logBuffer` is cleared without writing. On rollback, `logBuffer` is flushed to the `logs` SQLite table outside the failed transaction. Logs emitted outside a transaction insert directly into `logs`. Known gap (2026-11-13): `Logger` locates the open transaction through a ThreadLocal, not the coroutine context, so a thread switch inside a transaction defeats the buffering.

Reference location: web's DB worker. Whether web preserves error logs from a rolled-back transaction and where they end up should be checked.

To verify: Confirm web's worker handles transaction-failure logging by preserving error logs outside rolled-back transactions.

---

### PageBatcher with optimistic delete/move

Android: `editor/PageBatcher` holds an ordered queue of `Entry.Edit / Add / Delete / Move`. Debounce (`debounceJob`, guarded by `debounceLock`) cancels only the 500ms sleep coroutine and launches each flush in its own coroutine so a new push cannot cancel an in-flight transaction. Consecutive edits to a block are squashed via `combineGetdiffResults` before the transaction; any non-edit entry flushes the pending edit run first, then does its own op inside the same transaction. Local UI state (`PageSession.rows`) is updated optimistically for delete and move before the write lands, and `PageSession.applyRemoteRows` flushes pending edits before updating rows in place on Main.

Web: `db/batcher` queues only `Edit` and `AddBlock`. Delete and move go straight through `ui_actions` entry points (`delete_block`, `move_block`, `move_block_to_another_page`) which flush the batcher first, then take the write lock. Web does not queue them.

Reference location: `cqrs_state_synchronization/web_interface/src/db/batcher` and `web_interface/src/db/ui_actions`.

To verify: Decide whether Android's queue-them or web's flush-then-act is correct. Android needs the queue because touching a hardware keyboard can produce Enter-split while the user is still typing in another block, and a structural op that flushes immediately would block that other block's edit.

---

### Flush-failure reload instead of `APP_LOCKED`

Android: if a flush inside `PageBatcher.flushNow` fails, the transaction rolls back, the in-memory boss is now ahead of the DB, so `PageSession` rebuilds everything from the DB (destroy the boss, drop the queue) and shows a popup.

Web: on a failed flush, `APP_LOCKED` flips to `true`, the page background turns red, and the user is told to copy anything they need and refresh. Web can't force a reload because the user might lose in-memory state they care about.

Reference location: `cqrs_state_synchronization/web_interface/src/db/batcher/flush.rs` (the `lock_app_after_failed_flush` path).

To verify: Web can't auto-reload, so the Android answer will always differ here. Kept as a note so a future UI rewrite can decide whether to also introduce a visible APP_LOCKED-style state on Android instead of an automatic reload.

---

### Move Up / Down instead of drag

(Note 2026-12-12: there is no physics engine in the app any more; blocks sit in normal document flow and the block menu's Up/Down is still the only way to reorder.)

Android: block reorder is two buttons in the block action menu (opened by tapping the `::` handle, not a long-press) ("Up" / "Down"). No drag. The title can't move and nothing moves above it.

Web: drag the block handle to reorder, implemented by `drag_reorder_container`.

Reference location: `cqrs_state_synchronization/web_interface/src/drag_reorder_container`.

To verify: On a phone, drag-to-reorder competes with text selection and the scroll gesture. This is a UX choice, not a bug. Kept as a note so a future mobile-drag experiment can replace it if it works.

---

### Session id per process, not per navigation

Android: `SessionManager.initialize` reads the last stored id and sets `currentSessionId` to that + 1, synchronously, and persists it. Navigation does not bump it — `MainActivity` no longer registers a destination-changed listener. A read error or unparsable stored value leaves the counter alone rather than resetting to 0. `SessionMonotonicityTest` asserts it stays stable during a session.

Web: `init_session_id` in `db/init.rs` increments on each page reload.

Reference location: `cqrs_state_synchronization/web_interface/src/db/init.rs`.

To verify: Web reloads on navigation (browser refresh), so its "once per reload" and Android's "once per process" are the same shape conceptually. Android does not reload on navigation, so incrementing per navigation would mean an idle tap between pages burns a session id with no writes in it.

---

### (Superseded 2026-11-20, see "Eye hides the page after a drop" below) Nav "X" (Delete) button means disable

Android: the nav row button labelled `"X"` opens a "Delete Page" dialog (confirm button `"Delete"`) which calls `actions/disablePage`, setting the page's blocks and status to disabled and removing the page from the menu. No data is deleted.

Web: the menu button next to each title is an eye icon (SVG) labelled with the tooltip "disable page". Same behaviour.

Reference location: `web_interface/src/leptos_components/action_buttons/disable_page_button.rs`.

To verify: any future UI redesign can re-label the button. Nothing depends on the label except the e2e test text matcher.

---

### Dev Tools page + DevCheck registry

Android: page at route `test_results` (nav button "Dev Tools"). Both the nav button and the route are gated behind `BuildConfig.DEBUG` in `MainActivity`, so the page is unreachable in release even though its class is compiled in. `DevCheckRegistry.checks` is the one list of checks (`PASS`, `FAIL`, or `SKIP`). `DevToolsPage` runs them sequentially. Each logs `Log.i("DevCheck", "id=... status=PASS|FAIL|SKIP detail=...")`; the last line is `Log.i("DevCheck", "summary pass=N fail=M skip=K")`. `test_dev_checks` in the e2e harness navigates to the page, taps "Run all checks", waits for the summary line, asserts `fail=0`, prints every failed check's id and message.

Web: `web_interface/src/db/dev_actions.rs` has `insert_three_pages`, `delete_everything`, `reset_everything` exposed as buttons in a dev sidebar. No pass/fail check registry.

Reference location: `cqrs_state_synchronization/web_interface/src/db/dev_actions.rs` and `web_interface/src/leptos_components/dev_panel`.

To verify: If web ever wants an equivalent check registry, the shape here is the template: one list, one runner, one summary log line that e2e can read.

---

### Server sync via uniffi foreign-trait listener

Android: Rust owns the websocket (`shared_internals::socket_android::spawn`). Kotlin implements `LinkListener`, an uniffi `with_foreign` trait. Rust calls it from a background thread; Kotlin's implementation only does `trySend` on a `Channel`, then returns immediately.

Web: the spontaneous-push callback is a wasm-bindgen `Closure` that runs on the JS thread, so there is no thread handoff and no channel.

Reference location: `zakken_server/client_internals/server_link/src/lib.rs` (`forward_spontaneous`), `android_app/app/src/main/java/z/zndroid/sync/owner_of_interacting_with_server/SyncListener.kt`.

To verify: N/A — this is the correct uniffi shape for a foreign callback. No behavioural parity check needed.

---

### SpontaneousInbox channels

Android: `SpontaneousInbox.kt` holds the Channels that carry pushes from the Rust callback thread into the receive loop's coroutine. Four channels: `letters` (UNLIMITED, one per incoming letter), `socketReconnected` (CONFLATED, "log in again"), `loggedIn` (CONFLATED, "pull unsent"), `driftChanged` (UNLIMITED, one per drift push).

Web: no equivalent. Wasm runs on one JS thread, so the receive loop reads directly from the router's response stream.

Reference location: `android_app/app/src/main/java/z/zndroid/sync/owner_of_interacting_with_server/SpontaneousInbox.kt`.

To verify: N/A — Kotlin-thread plumbing.

---

### Auto-mint server_url

Android: `connectToSocket()` reads `server_url` from `key_value_storage`. If unset, it mints `ws://127.0.0.1:3000/ws`, stores it (so it's visible and editable via Database Inspector), and uses it. With `adb reverse tcp:3000 tcp:3000` set up, a fresh install just connects.

Web: hard-codes `ws://127.0.0.1:<port>/ws` in `owner_of_interacting_with_server/core.rs` because the browser and server share a machine.

Reference location: `android_app/app/src/main/java/z/zndroid/sync/owner_of_interacting_with_server/Core.kt` (`mintServerUrl`), `cqrs_state_synchronization/web_interface/src/owner_of_interacting_with_server/core.rs`.

To verify: fresh install with `adb reverse` set up should connect without touching Database Inspector.

---

### recoverUnknownPage

Android: when a letter arrives for a page the client doesn't have, `ReceiveLoop.recoverUnknownPage` fetches the page via `getPagesByIds`, applies it as `CreateNewPage` (and `DisablePage` when disabled), then re-applies the letter. If the server doesn't have the page either, the letter is acked and dropped (persisted in `seen_server_letters` so it doesn't replay).

Web: same logic in `main_for_applying_love_letter_from_server_to_app.rs`, no separate function name.

Reference location: `android_app/app/src/main/java/z/zndroid/sync/owner_of_interacting_with_server/ReceiveLoop.kt` (`recoverUnknownPage`), web's `main_for_applying_love_letter_from_server_to_app.rs`.

To verify: two clients, one creates a page, the other receives an edit for it before its own bootstrap has pulled. Compare with web's behavior on the same edge.

---

### Auto-mint default drift version on first connect

Android: fresh install has no `client_drift_version`, so `afterLogin` accepts the server's version and stores it. Lonewolf fires only when a stored version disagrees with the server's.

Web: same logic, `owner_of_interacting_with_server/main_for_login_and_registration.rs`.

Reference location: `android_app/app/src/main/java/z/zndroid/sync/owner_of_interacting_with_server/Login.kt` (`afterLogin`).

To verify: N/A — mirrors web.

---

### External transaction hook for e2e testing

Android: `TestTransactionReceiver` in `src/debug/` listens for three broadcast actions and calls `DbManager.beginExternalTransaction()`, `endExternalTransaction(commit = false)`, or `endExternalTransaction(commit = true)`. While `externalTransactionActive` is true, `withTransaction` runs its block inside the already-open transaction instead of starting a nested one. Used by the external Python/Appium test harness to wrap a whole test run in one transaction that rolls back at teardown. The receiver is debug-only (`src/debug`). `beginExternalTransaction`, `endExternalTransaction` and the `externalTransactionActive` branch in `withTransaction` live in `DbManager` in the main source set and ship in release (nothing in release calls them). In this mode a failing block is not rolled back: there is no savepoint, so partial writes from a failed batch stay in the open transaction until teardown, and the log buffer's rollback flush never runs. The e2e run therefore exercises the success path only.

Reference location: none. This is testing infrastructure, not a domain feature. A matching "server test mode" (see root TODO) is planned for the server.

To verify: N/A - this is a testing-apparatus choice, not a domain design.

---

### createNewPage emits two love letters

Android: `actions/createNewPage` inserts the page (page row, title block, body block, and a CreateNewPage letter), then runs `editBlock` on the title with `getDiff("", name)`, which inserts a second letter (EditBlock). Both happen in one transaction.

Web: `create_page` emits exactly one letter, a CreateNewPage carrying a title-bearing snapshot.

Reference location: web's `create_page` and the builder's `create_page`.

To verify: both orderings converge on the server, but Android sends two round-trips where web sends one. Decide whether the builder should take the initial title so one letter is enough.

---

### Eye hides the page after a drop

Android: the main-menu row button is an eye (content-desc `Hide <title>`), like web's disable button. No confirmation dialog. Press: eye closes, row dims; 1.5 s later the row plays a drop animation; only after it ends does `disablePage` run. Pressing the eye again before the drop starts cancels the hide (Android invention). Leaving the menu during the wait cancels it silently. If `disablePage` fails the row springs back and an error popup shows.

Web: eye button with tooltip "disable page", immediate, no animation.

Reference location: `web_interface/src/leptos_components/action_buttons/disable_page_button.rs`; Android `MainPages/NavRow.kt`.

To verify: the 1.5 s delay is Zakke's ask ("1.5 sec after the eye has been pressed"); decide whether web should get the same delayed drop.

---

### Disabled Pages screen is the only way to un-hide a page on Android

Android: dev-only route `disabled_pages`, reached from Settings > Developer > Disabled Pages. Two boxes, split the same way the mirror splits them: pages whose `is_part_of_main_menu_page` is `"true"` in the top box, everything else below. A main-menu row carries an open eye (content-desc `Enable <title>`) that calls `actions.enablePage`, which writes both the `pages.page_is_disabled` column and every mirror row of that page, and enqueues an `EnablePage` love letter. Rows outside the main menu have no eye: no menu lists them, so un-hiding them would be invisible. Refreshes on `menuTick`, so an enable from another client shows up without leaving the page.

Web: same screen at `/disabled_pages`, same split, same eye on the main-menu rows. Row class `disabled_pages_row`; the eye is `button.peek_button:has(circle)`.

Reference location: Android `MainPages/DisabledPagesPage.kt`, `db/reads/Reads.kt::getDisabledPages`, `actions/PageActions.kt::enablePage`; web `web_interface/src/leptos_components/disabled_pages/disabled_pages.rs`.

To verify: hide a page on the phone, open Disabled Pages, tap its eye; the row leaves the screen, the page returns to the menu, and a second client gets it back.

---

### No delete animation

(2026-12-12) The deleted-block drop is gone with the rest of the engine. A deleted block is removed from `PageSession.rows` and its DB delete is pushed immediately; nothing display-only is left behind. `GhostRow`, `PageSession.ghosts` and `GhostBlock.kt` no longer exist.

Web: no delete animation either.

To verify: delete a block from the action menu and Backspace an empty block; the blocks below close the gap at once.

---

### Cursor and selection preserved synchronously during block merge

Android: when merging blocks or deleting empty blocks via `onBackspaceAtStart`, `above.textFieldValue` has its `selection` set immediately to `joinOffset` / `targetOffset` synchronously, before the old block is removed. The caret itself is placed by the queue (`PlaceCaretInBlockOnceItsEditorIsReady`), which calls `Cm.setSelection` and then requests Android focus, rather than waiting for a later frame.

Reference location: `editor/PageSession.kt` (`onBackspaceAtStart`), `MainPages/ViewPage/EditableBlock.kt`.

To verify: hold Backspace across block boundaries; caret should remain at the end of the text in the block above and continue deleting smoothly.

---

### No indent transition

(2026-12-12) The indent settle animation is gone along with the engine's per-block animations. Typing the first character into an empty body block moves nothing.

Web: none.

To verify: type into an empty body block; it stays put.

---

### Blocks in normal document flow, built top-down

(2026-12-12, replaces the "Invisible cascade engine in ViewPage" entry.) Android has no physics engine. Every block is an ordinary div inside the shared host WebView, in normal document flow, so the page scrolls as one document and nothing about where a block sits comes from a simulation. The host page builds each block's editor top-down from its own queue, one per frame: the first block's editor is ready long before the rest are, which is what keeps the page-open number meaning "the top of the page is typable". Page order is pushed from ViewPage with `Cm.setOrder`, and an up/down move only changes DOM position, so it lands instantly.

Web: `web_interface/src/drag_reorder_container` is a visible drag-and-drop component with its own Rust engine.

Reference location: `android_app/app/src/main/assets/markdown_web_output/editor_host.html` (`zkHost.createBlock` / `setOrder`), `.../markdown_conversion/cm.kt` (`Cm.setOrder`), `MainPages/ViewPage/ViewPage.kt`.

To verify: open a long page; the top is typable before the rest have editors, the scrollbar keeps roughly the right length while it fills in, and Up/Down in the block menu reorders instantly.

---

### Settings page behind a cog

Android: main-menu top bar has a cog opening `SettingsPage`. Debug builds list Recovery, Database Inspector, Dev Tools, Import / Export and Disabled Pages there (they were NavPage buttons). Web has a dev sidebar instead.

Reference location: `MainPages/SettingsPage.kt`.

To verify: N/A, Zakke's ask. Add real settings sections here later.

---

### V3 migration drops and recreates `every_block_in_existence`

Android: `SchemaVersion.V2.updateOnce` performs the V2 to V3 migration by dropping `every_block_in_existence` and recreating it. `position` REAL became `frac_position` TEXT; no attempt is made to migrate existing rows, so block rows already on the device are lost on first launch after V3.

Reference location: none - one-time project-state choice. Web accepted the same data loss.

To verify: N/A once the project has real data. Until then, this is accepted data loss, not a design to keep.

---
### CM6 WebView bridge + CmHost event forwarding
Android: `markdown_conversion/cm.kt` is `object Cm` (Kotlin has no `mod`) wrapping one `WebView` per block. The bridge JS in `assets/markdown_web_output/editor_host.html` forwards the bridge's CustomEvent `"cm"` into a Kotlin `@JavascriptInterface` at `window.CmHost.postEvent(detailJson)`. The returned Boolean goes back to JS, which calls `ev.preventDefault()` on the CustomEvent if true — that is how a key press is "consumed". The bridge JS itself is the same `cm_bridge.js` web uses. All other bridge calls go through `evaluateJavascript`; `getText` / `getSelection` / `getContentHeight` are async, not synchronous like web's `extern "C"` `cm.rs`.
Web: `cm.rs` declares `extern "C"` wrappers around `window.cmBridge.*` with synchronous returns, and `window_event_listener_untyped("cm")` reads the CustomEvent directly. The `<div>` host is a Leptos component.
Reference location: `android_app/app/src/main/java/z/zndroid/markdown_conversion/cm.kt`, `.../assets/markdown_web_output/editor_host.html`; `cqrs_state_synchronization/web_interface/src/markdown_conversion/cm.rs`.
To verify: nothing in section 1 is checked on a device yet (2026-11-25). Typing, Enter split/merge, Backspace merge, arrow nav, block height and wikilink click all need a phone run before this entry can be trusted to describe working code.
---
### JS thread -> Compose Main thread handoff for key decisions
Android: `CmHost.postEvent` runs on the WebView JS thread, and `session.onXxx` cannot be called from it, so the `changes` handler runs inside `scope.launch { ... }` on Main. Since 2026-12-01 keys no longer travel this way while window capture is on: `input_capture.js` swallows them and the queue's executor decides against a snapshot taken at apply time. The `CmEvent.Key` branch that calls `decide` and `handleKeyIntent` is kept only for an editor whose capture is off. `cm.kt` posts every `evaluateJavascript` back to the UI thread via `webView.post { ... }`.
Web: single-threaded; `on_key`'s `Callback::run` executes on the same thread as the decision, and there is no second path.
Reference location: `android_app/app/src/main/java/z/zndroid/MainPages/ViewPage/EditableBlock.kt`, `.../markdown_conversion/cm.kt`.
To verify: with capture on, type and press Enter fast; every key should show as a queue item in the `PageInputExecutor` log and none as a `CmEvent.Key`.
---
### WebView height measured from `scrollHeight`
Android: CM6 renders with `overflow: visible` and no fixed height. `Cm.getContentHeight(id)` reads `document.getElementById('host').scrollHeight` in CSS px, `EditableBlock` uses that (+4) as the WebView's Compose height. CSS px == Compose dp here because `editor_host.html` sets `<meta name="viewport" content="width=device-width, initial-scale=1, ...">` and Android's WebView default density matches.
Web: CSS sizes the editor inside its container.
Reference location: `android_app/app/src/main/java/z/zndroid/markdown_conversion/cm.kt` (`getContentHeight`), `.../MainPages/ViewPage/EditableBlock.kt`.
To verify: check for clipped text or extra whitespace on the phone, especially with system font scale not at 1.0. If a phone clips, the fix is clamping `settings.textZoom` or dividing by JS `window.devicePixelRatio` inside the measure script.
---
### PageNav is a per-view callback, not a global router
Android: `mainOnLinkClick(command, rest, onOpenPage)` receives the navigation callback from `MainActivity` -> `ViewPage` -> `EditableBlock`. There is no singleton. The `MainActivity` closure also guards self-links (`targetId != currentPageId`), so a page linking to itself does not stack a duplicate nav entry.
Web: `page_nav.rs` calls `plexset_navigation_request(...)`, which is effectively a global `NavigationRequest` signal that a component inside the router picks up.
Reference location: `android_app/app/src/main/java/z/zndroid/markdown_conversion/main_for_on_link_click/page_nav.kt`, `.../MainActivity.kt`, `.../MainPages/ViewPage/ViewPage.kt`; `cqrs_state_synchronization/web_interface/src/markdown_conversion/main_for_on_link_click/page_nav.rs`.
To verify: `[[PageNav|<id>]]` inside a page navigates; a self-link no-ops; a link to a nonexistent page id opens an empty page rather than crashing.
---
### OnLinkClickError extends Exception
Android: `Result.failure(...)` requires a `Throwable`. Web's `OnLinkClickError` is a plain struct returned by `Result<(), OnLinkClickError>`. The Kotlin class extends `Exception(errMsg)` and `message == errMsg` — same three fields, one supertype.
Web: struct.
Reference location: `android_app/app/src/main/java/z/zndroid/markdown_conversion/main_for_on_link_click/on_link_click_error.kt`; `cqrs_state_synchronization/web_interface/src/markdown_conversion/main_for_on_link_click/on_link_click_error.rs`.
To verify: `[[PageNav|]]` (empty page id) shows the popup "Link command failed: PageNav needs a page id after the |, got nothing" and does not crash.
---
### Backlinks CRDT table removed; V5 derived from V4
Android: follows web commit `8ae8ab9b`, which deleted `tbl_backlinks` (no clean CRDT merge answer for "should this page be disabled?"; backlinks will be computed on demand from block content). `SchemaVersion.LATEST` becomes `V5`; `V4.updateOnce` drops the physical `backlinks` table (wrapped in try/catch so a DB that already dropped it is a no-op); `assertLatestMatchesBlueprints` no longer fetches the backlinks columns/fks; `SchemaGui` drops the backlinks row; `schema_drift_detector/src/registry.rs` drops the Entry; `V5_FROZEN_TABLES` is derived as `Version4.tables.filter { it.name != "backlinks" }` so no `Version5.kt` file is needed. `Version4.tables` stays as the frozen record of what V4 created. `BacklinksTableSchema` in `TableDescriptors.kt` is left in place; no caller was touched by this change.
Web: same deletion at the Rust side.
Reference location: `android_app/app/src/main/java/z/zndroid/db/migrations/SchemaVersion.kt` (`V4`, `V5`, `V5_FROZEN_TABLES`), `.../schema_drift_detector/src/registry.rs`, `.../db/schema/TableDescriptors.kt`.
To verify: fresh install bootstraps V5 with no `backlinks` table. A V4 DB runs `V4.updateOnce` -> dropTable(backlinks) -> returns `V5`. `Reads.kt` must not query `backlinks` (it does not: only `pages`, `every_block_in_existence`, `key_value_storage`).

(2026-12-12) The indent transition is removed entirely; see "No indent transition" above.

---
### Special menu: overlay adapted, marker spike not ported
Android: `MainPages/special_menu/` mirrors web's `leptos_components/special_menu/`. The double-tap trigger is ported from `android_labs/special_menu/MainActivity.kt::interceptDoubleTap`. Overlay is a centered Compose Box, not web's `<div id="menu_container">`.

NOT ported from the spike: `MarkerLogic`, `MarkerVisualTransformation`, BasicTextField marker badges, and the Copy/Cut/Delete/Clear action buttons. Those only work with Compose text fields; the block editor is now a CM6 WebView.

Production special menu scope: keyword picker + "link to existing page" → title search → insert wikilink.

To verify: not run on a device yet (2026-11-25). The double-tap pointerInput listens at `PointerEventPass.Initial` on the ViewPage container, ahead of the WebView's own gestures. If it ever fails to fire inside a block, the pointerInput needs to move up.

---
### Search parity with web (FTS5 + fallback)
Android: `db/reads/Reads.kt::searchPageTitles` mirrors web's `search.rs` directly. Queries with all words ≥ 3 chars run via `DbManager.searchFts5` on `every_block_in_existence` (matching against `fts5_every_block_in_existence`, initialized via `StorageInitializer`), then filters matching row IDs by `is_title = "true" AND page_is_disabled = "false"`. Shorter queries use the in-memory substring fallback.
Web: identical logic in `cqrs_state_synchronization/web_interface/src/db/reads_wrapper/search.rs`.

---
### Dual ABI native build (arm64-v8a + x86_64) and emulator auto-targeting
Android: Rust crates build both `arm64-v8a` (for physical phones) and `x86_64` (for PC Android emulators) via `cargo ndk -t arm64-v8a -t x86_64`. `update.sh` stages both into `app/src/main/jniLibs/`. `build_and_install.sh` defaults to physical devices when connected, but automatically detects and targets connected `emulator-*` instances when no physical phone is present without requiring an explicit `export ANDROID_SERIAL`.
Reference location: `android_app/build_and_install.sh`, `android_app/update.sh`, `build_all_android.sh`.

## 2026-11-30 Edit-title pen button on nav rows

Web's rename lives behind an ellipsis menu on the nav list; Android's nav rows have no menu at all (the 2026-11-20 lab port removed the ellipsis, the Rename button, and the Delete dialog). The pen button restores a direct path:

- `NavRow.kt`: new `PenButton` composable (canvas-drawn pen, one path, no library icon), placed between the title and the eye. Content-desc `"Rename <title>"` mirrors the eye's `"Hide <title>"` convention for the e2e harness.
- `NavPage.kt`: `RenameDialog` composable, prefilled with the current title. Confirm calls `actions/PageActions.renamePage`. Same in-dialog-error pattern as `NewPagePopup`: shows inline AND calls `GlobalPopupManager.showError`, so an e2e step still fails on a rename error.
- The pen is disabled while a hide is in flight (`pressed == true`) so two actions can't race on one row.

The web side has no equivalent because it still has the ellipsis menu. If web ever drops it, this becomes the reference.

## 2026-11-30 local export/import + NeedsReconcile gate

Web's export/import is a server-driven zip flow: the client sends Request::Export, the *server* walks its own pages into `export_temp/`, zips them into `~/Downloads`, and import pulls the zip back in cursor batches. Android does the same job entirely on-device, no server contact at either end, via SAF. Feature name is the same so the pairing is obvious; the mechanism is different enough to warrant this entry.

Files:
- `importexport/ExportFormat.kt` — JSON shape, `format_version: 1`, `{page_id, title, is_main_menu_page, blocks: [{block_id, content, meta}]}`. Fixes the two web-export bugs the plan doc calls out: disabled pages are skipped, `is_main_menu_page` is written.
- `importexport/Exporter.kt` — reads each non-disabled page's blob through `docFromSnapshot`, uses `freeze_doc_builder` to get the blocks, writes the file. No batcher flush is done: the export is a pure read, and a mid-write race only means one of two adjacent mirror blobs, each internally consistent.
- `importexport/Importer.kt` — parses, wipes every page-bearing table (`incoming_love_letters`, `every_block_in_existence`, `client_love_letter`, `seen_server_letters`, `pages`) inside one transaction, rebuilds each page with `freeze_doc` + `snapshot()` + the existing `buildMergeNewPage` builder, and writes via the existing `executePlan`. Writes zero love letters.
- `MainPages/ImportExportPage.kt` — debug-only route `import_export`, reached from Settings > Developer > Import / Export. Export is `CreateDocument("application/json")`, import is `OpenDocument`, no custom file extension (Android SAF does not expose one to the picker).

Refuses to import when any `ViewPage` is open (`OpenPageRegistry.openPageIds()`), because a page's in-memory session would have queued edits aligned to the old lineage; the flush-then-rebuild sequence would trip the same yrs array-length bug that was fixed today.

### NeedsReconcile

Web has `SyncMode::NeedsReconcile` as a first-class state (`drift_guard_and_ops`). Android has only `ConnState`, which is the socket's opinion of itself, not the dataset's. Import needs the latter: the rebuilt pages are a **new yrs lineage**, and updates from the old one must never merge into them (docs/sync_and_drift.md "Lineage"). So:

- `sync/owner_of_interacting_with_server/NeedsReconcile.kt` — `needsReconcile: StateFlow<Boolean>`, persisted in `key_value_storage.needs_reconcile`. Loaded in `MainApplication.onCreate` before `connectToSocket()`, so a gated restart stays gated through the first login reply.
- `syncMayRun()` widened from `connState == Connected` to `connState == Connected && !needsReconcile`. That is the gate predicate web's `sync_may_run()` uses.
- The nav banner condition in `NavPage` now reads `Lonewolf || LonewolfAndOffline || needsReconcile`, so the "Fix" button reaches Recovery from the import case without the drifter having to be with the socket down.
- `Recovery.kt` clears the flag at the end of `wipeLocalAndAdoptServer()` and `wipeServerAndPushMine()`, the two paths that end in a fresh server pull and therefore in a fresh lineage agreement.
- `Importer` sets the flag inside its own transaction via `persistNeedsReconcile(true)` and flips the in-memory value only after the transaction commits.

This is Android-only. Web has the same concept but as a separate crate; Android keeps the state in `key_value_storage` and reads it synchronously.

### launch_emulator.sh

`android_app/launch_emulator.sh` boots the e2e AVD (`emulator-5554`), waits for `sys.boot_completed`, verifies ABI, sets 720x1600 @ 280 dpi. Idempotent: if `emulator-5554` is already up, only the resize check runs. Same style as `install_on_emulator.sh` (checks the emulator serial, no prompt, clear failure text). The boot command inside it copies the one-liner from `docs/emulator_setup_guide.md` verbatim; change it there, then here.

## 2026-12-01 Editor text has one owner (the two-owner bug is fixed)

Was the one place Android diverged from web in a way that broke: Android
kept a Kotlin copy of each block's text and pushed it into CodeMirror, so
during a typing burst the copy lagged and the push moved CodeMirror's
document and caret backwards. That is the corruption written up in
`../../../docs/typing_corruption.md`.

Fixed by mirroring web's page input queue, one file per file, including one
file per item kind in `page_input_executor/`. `EditableBlock` no longer has
a `LaunchedEffect` that writes `row.textFieldValue.text` into CM6; the
`changes` event writes the row, and the reconcile item is the only thing
that writes into the editor. `syncedWithCm` and `lastKnownText` are gone;
one mark per block, `lastTextReportedByEditor`, replaces them.

Two pieces are Android-only and easy to break:

`ApplyEditorReportedText` writes nothing. Web's report moves
`last_text_reported`; here the report arrives *before* the `changes` event
that follows it, so moving the mark would make `handleChanges` read the
incoming change against a copy the app has not applied yet and drop it as
stale. That is the corruption the queue exists to remove. So the item
traces and returns.

Every read across the bridge is nullable and can time out
(`CM_BRIDGE_READ_TIMEOUT_MS`, 2 s), because `Cm.getText` / `getSelection` /
`getSnapshot` post to the WebView instead of returning synchronously like
web's `cm.rs`. No caller may read a null as an empty string: an empty block
and an editor that did not answer are different things, and writing the
second back as the first destroys text.

## 2026-12-01 E2E command bus over broadcasts

Web exposes its test hooks as `window.__*__` globals filled by
`expose_methods_for_testing/`. Android has no shared JS context to fill, so
the same idea is a debug broadcast receiver: one `am broadcast` per command,
reply written to `files/e2e_out/<req>.json`. Same purpose, different
transport. The commands are listed in `AI_READ_THIS.md`; open issues are in
`MISSING_AND_STALE.md`.

`E2eEditorRegistry` (block id → live WebView) has no web counterpart: the web
side addresses an editor by its DOM node inside one page, while Android has
one WebView per block.

## 2026-12-05 Editing lock

Android: `complex_state/EditingLock.kt` mirrors web's `complex_state/editing_lock.rs`, except it is a counter rather than a bool, so two overlapping merges cannot unlock each other's page. `ApplyLetter` holds it around the open-page path, and only when the page is open. Editors go non-editable through `Cm.setEditable` from one Effect in `EditableBlock`. Detail in `PAGE_INPUT_QUEUE_HANDOVER.md`.

Web: `complex_state/editing_lock.rs`, one global bool, read by `MarkdownConversion`.

Reference location: `android_app/app/src/main/java/z/zndroid/complex_state/EditingLock.kt`; web `cqrs_state_synchronization/web_interface/src/complex_state/editing_lock.rs`.

To verify: hold the lock and type. No keystroke should reach CodeMirror and the executor should log the wait. Not run on a device (2026-12-05).

## 2026-12-05 Failed-merge recovery rebuilds the session

Android: when a merge into an open page's live yrs doc succeeds but the db write fails, the session is marked (`PageSession.docIsAheadOfTheDb`) and rebuilt from the db through ViewPage's existing reload path. Nothing still queued is flushed into the poisoned doc. Detail in `PAGE_INPUT_QUEUE_HANDOVER.md`.

Web: drops `page.boss_of_yrs` so the next read rebuilds the doc, and leaves `page.blocks` and the caret alone.

Reference location: `android_app/app/src/main/java/z/zndroid/sync/owner_of_interacting_with_server/ApplyLetter.kt` (`discardingTheOpenPagesDocIfTheMergeFails`), `android_app/app/src/main/java/z/zndroid/editor/PageBatcher.kt` (`destroyWithoutFlushAsync`); web `owner_of_interacting_with_server/main_for_applying_love_letter_from_server_to_app.rs` (`discard_the_open_pages_doc`).

To verify: make `executePlan` throw inside a merge for an open page. The page should reload from the db, exactly one error popup should appear, and nothing typed during the merge should reach the db. Not run (2026-12-05).

## 2026-12-06 Typed text is finished when posted; the mirror is waited for only by split and merge

Android: the executor no longer reads the editor back after a typed character. All calls into one WebView share its post queue, so later reads and writes are ordered after the insert. Reconcile runs under `BlockRow.changesInOrder`, the same lock `handleChanges` holds while it writes the mark and the app's copy. `handleChanges` no longer compares its result with the editor's text, because under async events the editor is normally ahead of the event. Before a Split or MergeUp the executor waits (no polling, a `snapshotFlow`) until the app's copy equals the editor's text. Caret placement no longer waits five frames for focus; it logs one line, `caret placement ... landed=... cmHasFocus=...`.

Web: none of this exists. Its events are handled before the next item starts, so the app's copy is never behind and there is no race between reconcile and the event handler.

Reference location: `page_input_executor/` and `complex_state/page_input_queue/editor_handle.rs` in web_interface.

To verify: `-k test_003` (its matrix phase) and `-k test_004`, both passing as of 2026-12-06. The Android-only divergence to keep in mind: an insert followed by a delete that cancels out leaves the editor equal to the mark while two events are still in flight (see PAGE_INPUT_QUEUE_HANDOVER.md for the rule it could break).

## 2026-12-06 The current target was cleared by every typed character

Android: `runExecutor` did `current_target = result.target` after each item, but `AppliedItem.target == null` means "leave the target as it was" — only `PlaceCaret` and a caret destination ever name one. So the item after a typed character ran with no target and fell back to the block its keydown physically came from, which after a split is the block that was just split. A word typed into a block Enter had just created put its first character in the new block and the rest back in the old one. Fixed by assigning only when the result names a target.

Web: `current_target` has the same "null means unchanged" rule and was always written that way. The bug was in Android's translation of the rule, not in the rule.

Reference location: `page_input_executor/MainForApplyingQueuedPageInputInOrder.kt`.

To verify: type a word, Enter, another word, with no pauses. `test_004_markers.py` builds a five-line list in one burst and every word must sit in its own block.

## 2026-12-06 `cmBridge.hasFocus` did not exist, on either client

Android and web: `cm.rs` declares `cmBridge.hasFocus` and the executor calls it from caret placement and from the pointerdown re-focus, but no JS ever defined it. On web the call throws (`cmBridge.hasFocus is not a function`), which panics the wasm side with `RefCell already borrowed`. On Android `evaluateJavascript` swallows the error and answers `null`, which parses as `false`, so every focus question answered "no" and the `caret placement ... landed=true cmHasFocus=false` line carried no information.

Fixed 2026-12-06 by adding `hasFocus(id)` (returning `view.hasFocus`) to `markdown_js/src/editor.js`, rebuilding with `npm run build`, and letting `update.sh` copy the new bundle into Android's assets. The bundle is generated; never edit the copies.

Reference location: `cqrs_state_synchronization/web_interface/markdown_js/src/editor.js`.

To verify: web's `test_009` used to fail with `pageerror: cmBridge.hasFocus is not a function`. Web has not been re-run since the fix (2026-12-06).

## 2026-12-06 Executor trace and the focus_block diagnostic

Android: `TRACE_PAGE_INPUT` (default off) logs one line per applied item carrying `target_before`, `target_after`, `physical`, `resolved` and `ms_since_capture`. The cleared-target bug above was found by reading `target_before` against `target_after`. `QueueWentIdle` logs the target it keeps; it survives idle as of 2026-12-13. `focus_block` logs once on failure with `viewFocused`, `cmFocused` and `windowHasFocus`, so the three things that gate conflates can be told apart.

Reading a `target_before` that disagrees with `resolved` is the signature of the target rule picking the wrong block: `resolved` is the block the item was actually applied to. That is what named the 2026-12-13 `dd` bug.

Reference location: `page_input_executor/MainForApplyingQueuedPageInputInOrder.kt`, `app/src/debug/java/z/zndroid/E2eActionRunner.kt`.

## 2026-12-19 Top status line colour carried through Connecting

Android: `sync/owner_of_interacting_with_server/ConnState.kt` keeps the colour in its own `connColorState: StateFlow<Long>`, not in the enum: `ConnState.Connecting` has no colour of its own, and `setConnState(Connecting)` leaves `connColorFlow` alone, so the bar keeps the previous state's colour instead of blinking yellow while the socket retries. `MainContainer`'s `ConnectionStatusBar` collects `connColorState`. `connColorFor(state)` is the ARGB table.

Web: `ConnectionStatus::Connecting(&'static str)` carries the previous colour in the variant itself and `get_conn_color` returns it (`drift_guard_and_ops/client/src/connection_status.rs`). Android's enum is plain so the same value lives in the second flow; the shades differ (Android's grey / yellow / purple).

Reference location: `android_app/app/src/main/java/z/zndroid/sync/owner_of_interacting_with_server/ConnState.kt`, `components/MainContainer.kt`.

To verify: watch the top line while the server is down and the socket retries; it should stay green/grey instead of flashing yellow each reconnect attempt. Not run on a device (2026-12-19).

## 2026-12-19 PageNav links show the page title

Mirror of web, recorded here because the pieces otherwise read like an Android-only effect: `EditableBlock.kt` has a `LaunchedEffect` on `editorReady` that watches `row.textFieldValue.text`, takes `pageIdsInText(text)` (in `main_for_on_link_click/page_nav.kt`, mirror of web's `page_ids_in_text`), asks `db/reads/Reads.kt::getTitlesForPageIds` (mirror of `get_titles_for_page_ids`, disabled pages included) for the ids the block has not looked up yet, and pushes the whole known map with `Cm.setTitles`. Web does the same in `markdown_conversion.rs`; `decorations.js` draws the label and falls back to `PageNav` when the id is unknown.

Reference location: `MainPages/ViewPage/EditableBlock.kt`, `db/reads/Reads.kt`, `markdown_conversion/main_for_on_link_click/page_nav.kt`; web `cqrs_state_synchronization/web_interface/src/markdown_conversion/markdown_conversion.rs`.

To verify: `-k test_020` passes (2026-12-19): a typed `[[PageNav|<id>]]` draws the target page's title.

## 2026-12-20 Claim reported keys even while composing (Android switch in input_capture.js)

Android: `input_capture.js` has `setClaimReportedKeysEvenWhileComposing`, exposed as `cmBridge.setClaimReportedKeysEvenWhileComposing`. Off by default; `cm.kt`'s `onPageFinished` turns it on right before `setInputCaptureEnabled(true)`. With it on, a whitelisted keydown is claimed even when the browser marks it composing (isComposing or keyCode 229), using `e.key` or, when that is unusable, the physical `e.code`; an orphan `insertLineBreak` / `insertParagraph` / newline `insertText` becomes an Enter `key_press` unless a just-claimed Enter's one-credit flag says it is that Enter's native duplicate; the editor id falls back to the last editor still in the document. Why: an IME burst can leave Enter's keydown marked composing, and the old path skipped the keydown and prevented the line break, losing the Enter (test_010). Web leaves the switch off and is unchanged.

Reference location: `cqrs_state_synchronization/web_interface/markdown_js/src/input_capture.js`, `markdown_js/src/editor.js`, `android_app/app/src/main/java/z/zndroid/markdown_conversion/cm.kt`. Detail in `PAGE_INPUT_QUEUE_HANDOVER.md` ("IME composition").

To verify: `-k test_010` ten times (10/10 as of 2026-12-20). Residual risk: claiming Enter during a real soft-keyboard composition cannot be tested on the emulator; try Enter mid-word on a phone with the real keyboard. Soft keyboards send an empty `e.code`, so the fallback does not claim their events.

## 2026-12-20 Edit-page menu opens by holding the title (supersedes the 2026-11-30 pen button)

Web's edit-page popup (`EditTitleMenu`: title field, "Remove from menu", "Delete page", "Cancel") opens by clicking the pen button on a menu row. Android has no pen: tapping a nav row's title opens the page, and holding the title opens the same popup (`MainPages/EditPageMenu.kt`). The eye button is untouched. The 2026-11-30 pen button and `RenameDialog` are gone; `actions/renamePage` still exists for the dev/e2e `rename_page` command, while the popup's title field calls `actions/editTitle` (web's `edit_title`) on every input.

Everything else in the popup mirrors web: "Remove from menu" calls `changeMainMenuStatus(pageId, false)` and "Delete page" calls `disablePage` (no drop animation there, just the plain disable).

Reference location: `android_app/app/src/main/java/z/zndroid/MainPages/NavRow.kt`, `MainPages/EditPageMenu.kt`, `MainPages/NavPage.kt`; web `web_interface/src/leptos_components/action_buttons/`.

To verify: hold a nav title; the popup opens with the title prefilled, typing renames the page, Remove from menu drops it from the list, Delete page hides it.

## 2026-12-20 Received letters: per-letter builders, fix_if_mismatch

Web commit bcc1098 removed the Rust merge-plan layer (`build_merge_*`, `execute_plan`). Android's `ApplyLetter.kt` now uses the same per-letter builders and executors as web (`editExistingPage`, `createPageFromReceivedSnapshot`, `disable/enablePageFromReceivedLetter`, `changeMainMenuStatusFromReceivedLetter`), and ports web's `diff/check_diff.rs` + `diff/fix_if_mismatch.rs` as `sync/.../MirrorFix.kt::fixIfMismatch`, which rebuilds a page's mirror rows from the yrs doc when they disagree after a merge. `Importer.rebuildPage` uses `createPageFromReceivedSnapshot` too.

To verify: `-k test_001` (web edit into open Android page) and the full suite (15 passed, 2026-12-20).

## 2026-12-20 Soft keyboard opens on a click only, and never composes

Android: the soft keyboard is gated by `ReceivingInput` (block id or null). The host WebView is an `ImeGatedWebView` that is non-focusable (and non-focusable in touch mode) while the gate is closed, and returns a null input connection; `ReceivingInput.onChange` makes it focusable, takes Android focus, `restartInput`s and shows the IME (or drops focus and hides it). Click detection is one place: `editor_host.html`'s click classifier (primary pointer, at most 12 px, at most 500 ms, `pointercancel` = not a click). An editor click reports `tap` 300 ms after lift (a new touch in that window cancels it); `tap_outside` turns the gate off; chrome and block padding report nothing. `Cm`'s `tap` handler turns the gate on, then `showImeIfReceiving` + `focusKeepCaret`. Structural caret placement still turns it on. `ViewPage` watches `WindowInsets.ime`: an IME visible with the gate closed and no menu open is hidden; an IME that goes visible -> hidden while the gate is open (system back gesture) turns the gate off after a 300 ms settle. Detail in `PAGE_INPUT_QUEUE_HANDOVER.md` ("The keyboard opens on a click, not on a touch").

Android also stops the IME composing: `ImeGatedWebView.onCreateInputConnection` sets `inputType` to `TYPE_CLASS_TEXT | TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | TYPE_TEXT_FLAG_NO_SUGGESTIONS` (plus `IME_FLAG_NO_PERSONALIZED_LEARNING`). Without it the IME starts a composing region on every focus change (a split's new block) and `cm_bridge.js` leaves composing input to the browser, so letters land a block late (test_008). Cost: CJK input loses composing and candidate conversion.

Debug e2e hooks: `hold`, `drag`, `receiving_input` in `E2eTapAndMenuCommands`, `adb.py` `ime_shown()` via `dumpsys`, and `focus_block` calls `ReceivingInput.turnOn` + `imeGateOpened` (a headless caller has no click). Test: `test_021_keyboard_on_click.py`.

Web: none. One page, one focus owner, the browser raises its own keyboard and lets it compose.

Reference location: `android_app/app/src/main/assets/markdown_web_output/editor_host.html` (click classifier), `markdown_conversion/ImeGatedWebView.kt`, `PageEditorHost.kt`, `cm.kt` (`tap`), `complex_state/page_input_queue/ReceivingInput.kt`, `MainPages/ViewPage/ViewPage.kt` (IME backstop).

To verify: `-k test_021` (hold and drag never change the IME, tap raises it, drag with keyboard up keeps it up) and the full suite 16/16 (2026-12-20). Residual risk: a real soft keyboard on a phone may still honour `restartInput` differently; CJK input is not supported while the keyboard is attached to the editor.

## 2026-12-24 The in-app keyboard replaces the system IME on the editor

Android: the block editor no longer attaches any system IME. A Compose keyboard
(`keyboard/`) feeds the page input queue through `sendKeyboardInput(blockId,
KeyboardInput)`; `ImeGatedWebView`, `ViewPage`'s IME insets watcher
(`WindowInsets.ime`), the `keyboardController.hide()` calls, `Cm.tapOutsideSink`,
`EditorHandle.requestAndroidFocus`/`dropAndroidFocus`, and the CM-focus /
Android-focus dance in `PlaceCaretInBlockOnceItsEditorIsReady` are all gone.
`PageEditorHost` builds a plain `WebView`. `MainApplication` and `cm.kt`'s
`onPageFinished` no longer enable `input_capture.js` (web still does; the file
is shared and unchanged), and `setClaimReportedKeysEvenWhileComposing` is never
turned on. `MakeEditorNonEditableWhileLockedOrHidden` is no longer called from
EditableBlock: the CM editors are created with `EditorView.editable(false)`
(4th/5th JS argument to `cmBridge.createEditor`) and never focused, so
`user-select: none` and CM's own caret hidden by CSS in editor_host.html.

Taps, caret, selection (all app-owned): `editor_host.html`'s click classifier
reports `tap {id, offset}` (`cmBridge.posAtCoords(id, x, y)`, new in editor.js)
300 ms after lift and drops it if another touch arrives (double tap = special
menu via Compose `interceptDoubleTap`, and changes nothing). cm.kt toggles
`ReceivingInput` (tap on the same block closes the keyboard, another block
moves it, outside turns it off) and pushes ONE queue item
`UserPointedAtEditor(id, CaretPlace.At(offset))`; the executor places the
caret only. The app caret is a CM decoration: `decorations.js`'s `appCaretField`
(draws `.cm-app-caret` at the selection head when `setAppOwnedCaretEffect(true)`,
and a `.cm-app-selection` mark for any non-empty selection always),
`cmBridge.setAppOwnedInput(id, on)` called by ViewPage for the receiving block
only; CSS blink keyframes in editor_host.html. `ReceivingInput` is Compose state
(`isVisible`, `current`, `turnOn`, `turnOff`). Back hides the keyboard before
leaving the page. Long press 500 ms still on an editor selects the word
(`cmBridge.wordAt`) and shows the Compose `SelectionActionBar` (Copy, Cut,
Select all; cut pushes a Delete key press). The `cm_input`-based double-tap
guard in editor_host.html is still present but inert (no `cm_input` events).
Debug: `keyboard_up` command (`{"up": ReceivingInput.isVisible, "block":
current}`), `QueuedInput.Marker` + `pushMarkerAndReturnItsSeq` for
`awaitQueueDrained`, `seqOfTheLastAppliedItem` AtomicLong in the executor,
`PressedKey` = Enter/Backspace/Delete. `SettingsPage` has a "keyboard" section
(favourites + default in `key_value_storage`: `keyboard_languages`,
`keyboard_default_language`; default English). `test_021` reads `keyboard_up`.
Docs: `in_app_keyboard.md` is now the description of what is built.

Web: none. The shared `markdown_js` gains `posAtCoords`, `wordAt`,
`setAppOwnedInput`, and the decorations.js app-caret field, all inert on web
(createEditor without the appOwned argument behaves as before).

Reference location: `android_app/docs/in_app_keyboard.md`,
`keyboard/`, `MainPages/ViewPage/ViewPage.kt`, `markdown_conversion/cm.kt`,
`assets/markdown_web_output/editor_host.html`,
`cqrs_state_synchronization/web_interface/markdown_js/src/{editor,decorations,theme}.js`.

To verify: `-k test_021`, `-k test_003`, `-k test_010`, `-k test_019`, full
suite. Run `cqrs_state_synchronization/web_interface/rebuild_markdown.sh`,
then `android_app/update.sh` (copies cm_bridge.js), then build_and_install.sh.
