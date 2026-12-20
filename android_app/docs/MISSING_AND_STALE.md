# Missing and stale - Android

Living list, started 2026-10-31. Re-verified against the code on 2026-11-13. A 2026-11-15 session fixed a batch of items; the summary is at the top of this file. If an entry in the body contradicts the 2026-11-15 summary, the summary is newer.

Sections are ordered by how likely the item is to bite.

## Server interaction (sync) — shipped 2026-11-15

Android now talks to `zakken_server` over a websocket. The wire lives in Rust behind uniffi (`zakken_server/client_internals/server_link/`, wrapping `shared_internals` which is shared with web); the Kotlin business logic lives in `z/zndroid/sync/owner_of_interacting_with_server/` and mirrors web's `cqrs_state_synchronization/web_interface/src/owner_of_interacting_with_server/` one file per file.

Works end-to-end (first run against a live server, 2026-11-15): connect, login, receive queued letters, apply them, ack them. Verified on a real phone: 50+ queued letters drained and applied, no duplicate pushes after ack.

Exists but not yet exercised: send path (Android edit → server), two-client visibility (Android edit → web, web edit → Android), drift/reconcile flow end-to-end, `wipe_dataset` end-to-end, `TheDriftVersionChanged` push handling.

(In the receive direction, the cross-client suite has since covered receiving pushed pages on a connected and empty client, pages created after it connected, and surviving a server wipe with reset and re-register. Nothing exercises Android→server→web yet, so the send path is still the untested half.)

Now exists: recovery UI (`MainPages/RecoveryPage.kt` + `sync/.../Recovery.kt`). Reconcile UI (server-wins on conflict). Wipe-self-and-adopt-server. Debug-only wipe-server on the recovery screen. `NavPage` conn-status banner (shows only on Lonewolf / LonewolfAndOffline, with a "Fix" button to `RecoveryPage`; not shown when Connected, so the recovery screen is unreachable from a healthy client — that's a known gap). `menuTick` observer on `NavPage`. ViewPage remote-edit merge via `editor/OpenPageRegistry.kt` (a letter for an open page merges into the live doc rather than being deferred).

The old "## Android has no server interaction" section below is historical. It describes what was missing before 2026-11-15 and should not be read as current state.

## 2026-11-20 lab UI port: open items

Built (compiles; steps 3-7 NOT run on a device, e2e NOT run since step 2). See AI_READ_THIS.md "UI port from the lab".

- REMOVED 2026-12-12: the cascade engine in ViewPage (`cascade/*`) is gone, and its risks went with it. What replaced it has not been run on a device: see "Blocks in normal document flow, built top-down" in INVENTED_ON_ANDROID.md. Remaining risk, from reading only: the host page builds editors one per frame from its queue, so the bottom of a very long page fills in over a few hundred ms. Nothing waits on it, but a test that assumed every editor exists immediately after open would now be wrong. Still true from the old note: every block is composed (no lazy list), so very long pages cost more than a lazy list would.
- REMOVED 2026-12-12: `librapier2d_wrapper.so`, `cascade/rapier2d_wrapper.kt` and the `android_app/rapier2d_wrapper` crate are deleted; `update.sh` and `build_all_android.sh` no longer name them. Still true: `app/build.gradle.kts` and `keepRules/rules.keep` were not changed; release/minify (R8 would need keep rules for JNA and uniffi) was not checked.
- REMOVED 2026-12-12: there is no delete ghost any more, so this is moot.
- Eye on NavPage: leaving the menu during the 1.5 s wait cancels the hide silently (page stays visible, nothing changed). Pressing the eye again before the drop cancels it (Android invention).
- e2e: `flows.py` was updated by reading for the cog, eye (`Hide <title>`, 10 s wait) and toast popups (`ui.py`), but only the toast change was run (green). `flows._row_sibling` and `flows.rename_page` are stale and unused. The `ops.*` dev checks drive `PageSession` headlessly; unrun.
- Settings page only has the Developer section. The lab's SettingsModalLab (appearance, editor, privacy sections) is a mock and was deliberately not ported.
- Stale below: entries about `NavPage` "X"/Delete dialog, `GlobalPopup` Snackbar behaviour, ViewPage `LazyColumn`/`animateScrollToItem`, and the `Theme.kt` dynamic colour entry describe the pre-2026-11-20 code.

## 2026-11-25 CM6 markdown editor port: shipped, defects listed here are fixed or superseded
Section 1 of the "recent web features on Android" task. `markdown_conversion/` added (`cm.kt`, `edit.kt`, `keys.kt`, and `main_for_on_link_click/` with one file per command). `EditableBlock` is now a per-block `WebView` hosting CM6 instead of `BasicTextField`. `MainActivity` wires `onOpenPage` through `ViewPage` to `EditableBlock` for `[[PageNav|<id>]]` navigation. Inventions are in `INVENTED_ON_ANDROID.md`.

What's done (2026-11-25):
- Compiles under `SCHEMA_DRIFT_CHECKED=1 ./gradlew test`.
- Backlinks CRDT table removal followed from web commit `8ae8ab9b`: `SchemaVersion.LATEST` is now `V5`, `V4.updateOnce` drops the physical `backlinks` table, drift detector's registry entry deleted, `V5_FROZEN_TABLES` derived from `Version4.tables` with `backlinks` filtered out. No new `Version5.kt` file.

What's not done:
- **Nothing run on a device yet.** Compilation is not a smoke test. Typing, Enter split, Backspace merge, arrow nav, block height and wikilink click are all unverified. (Situational as of 2026-11-25 only; kept for the shape. Device runs since then found and 2026-11-30 fixed the two bugs in the "bugs found on device" section.)
- Sections 2-5: all shipped since. Special menu 2026-11-25, edit-title pen button and import/export 2026-11-30. See the later sections in this file.
- Backlinks view is out of scope for the task; not added.

Editor-related entries elsewhere in this file (and in `AI_READ_THIS.md`) that describe the pre-CM6 code:
- The FIXED 2026-11-19 entries about `EditableBlock.onValueChange`, `Shift+Enter`, and non-collapsed `selection.collapsed` fall-through to `BasicTextField` describe code that no longer exists. The *rules* they encode still apply, but the entry points are now `markdown_conversion/keys.kt` + `handleKeyIntent` + `PageSession.onInput`. `BasicTextField`, `onValueChange`, and the `Key.Enter` preview handler are gone.
- `BlockRow.focusRequester` still exists but nothing in `EditableBlock` uses it. `PageSession.onBackspaceAtStart` and `onDeleteBlock` still call `focusRequester.requestFocus()` inside `runCatching`; those are harmless no-ops now (focus is applied by `page_input_executor/PlaceCaretInBlockOnceItsEditorIsReady.kt`). Not fixed.
- `PageSession.onMultiLineInput` still exists; nothing in the CM6 editor path calls it. Multi-line paste is text inside the same block on the CM6 side; the old code that split into new blocks is only reachable from headless calls (if at all).
- Editor `FocusRequester` references in `AI_READ_THIS.md` are updated to the `Cm.setSelection` / `Cm.focusKeepCaret` shape.

Known risks until a device run confirms otherwise:
- The `SCHEMA_DRIFT_CHECKED=1` bypass was used for the last compile. `./build_and_install.sh` without the bypass still runs `schema_drift_detector`, which needs to succeed for `preBuild` to pass. The backlinks removal in `registry.rs` unblocks the previous `tbl_backlinks` errors; no other registry entries were touched.
- WebView height measurement depends on the `<meta name="viewport">` in `editor_host.html` matching Android's WebView default density. Any clipping / extra gap on the phone points here.

## 2026-11-15 session: fixed

Session, storage, DbManager, Logger, popups. The session id no longer bumps per navigation — the `addOnDestinationChangedListener` in `MainActivity` is gone. `SessionManager.initialize` sets `currentSessionId` to `stored + 1` synchronously and persists it, and returns on read errors instead of resetting the counter to 0. `StorageAccess.setValue` does the DB write first and updates `FastStorage` only after, and reads `key_value_storage.value` by column name. `StorageInitializer` takes the `LiveForever` directly, treats a read error as `LocalDbError.QueryFailed`, and no longer goes through `DbManager`. `DbManager.init` sets `db` only after migrations and storage init succeed; `readyDeferred` completes exceptionally on failure and `MainApplication` catches it and logs. `init` runs under `dbMutex`, so a second concurrent call cannot race past the `db != null` check. `DbManager.updatePageSnapshot`, `getPageSync`, `addPage`, `renamePage` and `deletePage` are deleted; `hardDeletePage` now also deletes `client_love_letter` rows for the page. `Logger` has a `SupervisorJob` and surfaces a write failure to Logcat; the `details` / `detailsType` fields are gone. The transaction buffer is found through the coroutine context, not a `ThreadLocal`, so a thread switch inside a transaction still routes to the right buffer. `Logger.i/w/e/log` and `ViewPageLogs.*` are `suspend` because of that. `LogDateHelpers` returns milliseconds and uses the device's zone. `GlobalPopup` uses `Channel(UNLIMITED)` (popups are no longer dropped before first composition), `collect` instead of `collectLatest` (back-to-back messages queue), and info popups use `secondaryContainer` instead of `errorContainer`; `show` and `showError` are not `suspend`. `MigrationManager.readCurrentVersion` throws on unexpected failures and `migrate` throws if `updateOnce` does not advance. `SchemaVersion.assertLatestMatchesBlueprints` skips only on `UnsatisfiedLinkError` / `NoClassDefFoundError` and names the table and first differing column. `ExpectedSchema.schemaVersion` derives from `SchemaVersion.LATEST.version`. `FORME.txt` drops the `level:ERROR` filter on the GlobalPopup tag.

Editor. `PageBatcher` has a `destroy()` that cancels its scope and refuses later pushes; `closeAndFlush` / `closeAndFlushAsync` are renamed to `flush` / `flushAsync`. `PageSession.destroyAfterFlush()` flushes, destroys the boss, then destroys the batcher, and `ViewPage` calls it on reload. `DbManager.executeNative` and `withTransaction` run their bodies on `Dispatchers.IO`, so callers on Main suspend instead of running yrs / uniffi work on the UI thread. `EditableBlock` consumes Shift+Enter, guards on `selection.collapsed` for Enter/Backspace/arrows, subtracts newlines before the cursor on the soft-keyboard path, and disables the title's Down button. `NewPagePopup` reads `LocalView.current` inside the `Dialog` content so the window tweak runs, and trims the name. `ViewPage` no longer writes `CURRENT_DOCUMENT` and shows a real error and Back button when the load fails.

Page actions, nav, dev tools. `NavPage` scrolls to the renamed page by id (from a `refreshPages` callback) instead of racing a size change, and has in-flight guards on Create/Rename/Delete. Dev routes (`test_results`, `admin_view`, `db_gui`, `schema_viewer`, `inspect_table`) are gated behind `BuildConfig.DEBUG` in `MainActivity`, and the Admin and Inspector buttons are gated in `NavPage` and `ViewPage`. `DevToolsPage` wraps runs in try/finally; the card's tap toggles the detail and a separate Run button runs the check; wipe and seed log their result. `DevCheckRegistry.runOne` catches `Throwable`. `Actions.wipeAllPageData` deletes children before `pages`.

Tests, DB, shell. `RegisterTests.kt` exists, so `./gradlew test` compiles; `BuildVerificationTest` treats `NoClassDefFoundError` as a skip. `app/proguard-rules.pro` created (empty header) so the release build type's `proguardFiles` reference resolves. `MigrationTest` bootstraps V0, runs the walk and verifies V3, plus the fresh path. `TransactionTest` uses `awaitReady()` and reads `value` by name. `ThreadUtils.kt` is deleted and `LocalDbError` moved to its own file. `FastStorage.drop` / `exists` and the `RefreshCondition` / `DropCondition` placeholders are gone. `build_and_install.sh` captures `dumpsys` into a variable before grep. `update.sh` checks every source file exists before deleting anything, and copies `smart_frac_index`. `smart_frac_index/build_android.sh` and `src/bin/uniffi-bindgen.rs` exist; `build_all_android.sh` runs `smart_frac_index` first. `OpsChecks.verifyMirrorAndOrder` is `suspend`. `moveCrossPage` verifies the block left the source and appeared in the target with matching content. `deleteRules` adds a positive case. `withScratchPage` returns `Unit`.

V6 (2026-12-01). `Version5.kt` still holds `pages.page_status` (BLOB) and that is correct: it is the frozen snapshot of what V5 created, not the live shape. `Version6.kt` is the live shape, with `pages.page_is_disabled` (TEXT, default "false") at index 3. Anything that compares against `Version5.tables` must not be believed about the `pages` table. `V5.updateOnce` converts the old `YrsActivePages` blobs to text and renames the column in place with `fundamentallyEditExistingCol`; `swapColumns` is a per-row value swap, not a column rename, so it is not part of this.

Schema drift detector. Built at `android_app/schema_drift_detector/`. Runs on host, before every Gradle build (preBuild hook) and in `build_and_install.sh`; runs warn-only at the end of `update.sh` / `build_all_android.sh`. Compares frozen `Version<N>.kt` against live Rust, `TableDescriptors.kt` against live Rust, version plumbing, native lib freshness, and Rust fn coverage. Also handles `seen_server_letters` at V4 (added 2026-11-15).

## Still open after 2026-11-15

A failed `PageBatcher` batch is dropped and the page reloads. This is the intended failure strategy: reload from DB is Android's replacement for web's `APP_LOCKED`, and the drain happens before the write so the retry path doesn't loop. Edits pushed during the failed write stay queued and are flushed by `destroyAfterFlush` before the boss is destroyed. The one loss is the batch that failed to write — that's the reload's job to make visible.




`SchemaVersion`'s V0/V1/V2 `updateOnce` steps still swallow exceptions.



Positional column reads remain in `SchemaVersion.V0` (frozen, fine).

The e2e external transaction has no savepoint, so a failing block under e2e leaves its earlier writes in the transaction until teardown. Cannot be fixed in Kotlin: `LiveForever` (z_db) exposes `beginAllOrNothing` / `everythingWentPerfectly` / `regretEverything` only, no `savepoint` / `releaseSavepoint` / `rollbackTo`. Adding savepoint support is Rust-side work in z_db, out of scope for the Android-only session. Documented as a known limitation of the e2e harness.



## Android has no server interaction (HISTORICAL, superseded 2026-11-15)

Superseded by "Server interaction (sync) — shipped 2026-11-15" above. Kept for the pre-sync state.

Before 2026-11-15, Android was local-only. Nothing synced. The one function that exists to trigger a send is a do-nothing stub:

    // z/zndroid/actions/Kick.kt
    fun kickSend() {
        // future: notify the sender that client_love_letter has new rows
    }

Every committed write already calls it (actions, PageBatcher flush), so the wiring site exists. Nothing calls a server. What a working sync needs, roughly in dependency order:

- A socket layer. Reference: `cqrs_state_synchronization/web_interface/src/owner_of_interacting_with_server/` and `zakken_server/client_internals/shared_internals/`.
- Login/register handshake. Same reference.
- A send loop that drains `client_love_letter` rows and posts them as love letters. Reference: web's `send_unsent_love_letters_to_server_if_there_are_any.rs`.
- A receive loop that pulls unsent letters and applies them to the local docs. Reference: web's `main_for_receiving_spontaneous_love_letters_from_server.rs` and `main_for_applying_love_letter_from_server_to_app.rs`.
- Sync mode and the gate every sync-touching path reads. Reference: web's `sync_mode.rs`, template's `shared_owners/client_status.rs`. Connection states on web include `Lonewolf` and `LonewolfAndOffline` (spelled that way in Rust).
- Drift version handling. Every message sent to the server carries the client's current drift version, taken from a stored value that only the recovery verbs update. The server refuses any request whose version doesn't match; register, login and GetCurrentDrift are exempt because they are how a client learns the version. Login's reply carries the current version, the reason it changed, and an optional solution picked by whoever caused the drift (wipe-and-adopt-server, reconcile, or absent meaning the user picks). On mismatch at login the client transitions to lonewolf.
- Every spontaneous love letter from the server carries the drift version the server is on. The client checks it against its own and throws the letter away on mismatch.
- A server push saying the drift version changed, sent just before the server closes the socket. On receipt the client reconnects and re-logs-in, which is where it learns the new version.
- Reconcile and the other data-management verbs (wipe server, adopt). Reference: web's `owner_of_sync_state_and_recovery/`, template's same. Reconcile exists on web as a full flow (`cqrs_state_synchronization/web_interface/src/leptos_components/reconcile_page/`) using four wire requests: `GetPageFingerprints`, `GetPagesByIds`, `GetReconcileVersion`, `ReconcileLetters`. Fingerprint is SHA-256 of the page blob, computed by `drift_guard_shared::fingerprint`. Reconcile uses a separate `reconcile_version` counter so two reconcilers can't both succeed off the same snapshot. See `ZakkeN/nov11.md` and `ZakkeN/zakken_server/guide_to_interacting_with_server.md`.
- Reconcile does NOT drain the outbox (`ZakkeN/nov12claude.md`). It fingerprints local pages against the server's (block texts only), shows one card per differing page (client-only pages get no card), sends ONE `ReconcileLetters` batch, then wipes the client locally and pulls the server dataset. Android's `client_love_letter` queue semantics should be designed with that in mind.
- A client-status derivation for the page title and any UI state that depends on connectivity.
- Manifest and backup prerequisites (read 11-13). `AndroidManifest.xml` has no `INTERNET` permission, so the socket layer needs `<uses-permission android:name="android.permission.INTERNET" />` first. It also has `allowBackup="true"`; Both XML files were read 11-13 and are the unedited template: `data_extraction_rules.xml` has an empty `<cloud-backup>` (no include or exclude) and no `<device-transfer>` section, so Android backs up and restores everything under the app's data directory, `my_database.db` included, and `backup_rules.xml` (`fullBackupContent`, which only API 30 and older read) is unused at `minSdk` 31. A restore happens on new-phone setup or a Play reinstall, not on `adb install -r`. A restore onto a second phone would then carry over the first phone's `user_id`, session counter and unsent `client_love_letter` rows. Decide this before sync lands, for example by excluding the database in `data_extraction_rules.xml` (it governs on Android 12+, and `minSdk` is 31).

None of that exists. When the first piece lands, several items below become "obviously follow from this", so start at the top.

## Bugs in the code

Historical record from 2026-11-13. Many entries below were fixed on 2026-11-15 (see the "2026-11-15 session: fixed" summary above). Only entries re-verified since then are current; the rest are kept so history isn't lost. Re-verify against the code before acting on any entry.

- Under the e2e external transaction (`externalTransactionActive`), `withTransaction` never enters the log-buffer path and the routing element's `logBuffer` is never used. Logs written during a test go straight to the DB and are rolled back with the rest at teardown.
- The `logs` table is nearly empty in practice (11-13 grep of `app/src`). The only callers of `Logger.i` / `Logger.e` are in `ViewPageLogs`, and `ViewPage` calls three of its five helpers (`logPageInit`, `logPageLoadSuccess`, `logPageLoadError`), so each page open writes two rows. `logBossInstanceError` and `logDocEventError` have no caller, and `Logger.w` has none. Save failures, migrations, actions and the batcher log nothing (they use popups). Either log from those paths or stop describing the table as a record of failures.
- `Storage/StorageAccess.getUserId` returns `""` when the key is missing, with no error and no log. An empty user id would be written into every yrs doc created afterwards. `StorageInitializer` normally prevents it.
- FIXED 2026-11-19: `EditableBlock.kt` & `PageSession.kt`: `onValueChange` routes any text containing `\n` or `\r` to `PageSession.onMultiLineInput`, which splits normalized lines into blocks while preserving prefix/suffix text and cursor offset; `onPreviewKeyEvent` consumes `Shift+Enter` and guards `Enter`/`Backspace`/`DirectionUp`/`DirectionDown` on `selection.collapsed`.
- `executor/Operations.kt::insertPageRequiresThreeDbInserts` does four inserts (page row, title block, body block, love letter). The name is stale.
- Focus and scroll: the scroll to a focused row is `listState.animateScrollToItem(index)` inside each block's own `LaunchedEffect`; `ViewPage` has no page-level effect (older docs said it did). The effect only exists for a composed block, so a new row that lands below the visible area may not be composed, and then neither the scroll nor the focus happens until the user scrolls.
- External transaction mode (`DbManager.externalTransactionActive`): `withTransaction` runs the block inside the open transaction and has no savepoint. A block that throws returns a failure, but its earlier writes stay in the transaction until teardown. In production the same failure rolls back. So the e2e run never exercises the rollback path, and a failed batch under e2e leaves half-applied rows. `LiveForever` (z_db) exposes no `savepoint` / `releaseSavepoint` / `rollbackTo`, so fixing this is Rust-side work in z_db.
- FIXED 2026-11-19: `ViewPage.kt` `onDispose` calls `OpenPageRegistry.unregisterAndClose(session)` (which runs `PageSession.destroyAfterFlushAsync()` and tracks the `Job` per `pageId`), and `ViewPage`'s load `LaunchedEffect` calls `OpenPageRegistry.awaitPendingClose(pageId)` before reading the DB.
- `actions/PageActions.renamePage` always sends `Replace`, so the known non-ASCII `Delete`/`Replace` miscount in yrs (`SHARED_MEMORY.md`) applies to it: renaming a page whose current title contains å/ä/ö or emoji probably ends in "Rename failed: rename readback mismatch" and a rolled-back transaction, not a rename (the readback check stops it corrupting data). Creating such a page is unaffected (insert at 0). Typed edits that produce Delete/Replace diffs in text with such characters are exposed too, and the Kotlin block-edit path has no readback. From reading; not run; the Rust side not checked.
- `actions/PageActions.kt::createNewPage` then runs `editBlockRequiresThreeDbInserts` on the fresh boss, so a new page emits two love letters (CreateNewPage and EditBlock). Web emits one. Not a bug; noted for a future alignment pass.
- `actions/MoveBlock.kt::moveBlockToAnotherPage`: fixed 2026-11-19 — flushes any registered `OpenPageRegistry` sessions for source and target pages before taking `WriteLock` (unregistered sessions such as `OpsChecks` scratch sessions still flush explicitly).
- `editor/PageBatcher` creates its own `CoroutineScope(Dispatchers.IO + SupervisorJob())` that is never cancelled. One per opened page; harmless in size but never released.
- `editor/PageBatcher.closeAndFlush` is `flushNow` and closes nothing, so the name is wrong. Rename it `flush`, or give the batcher a real close that cancels the scope and refuses later pushes.
- `editor/PageBatcher` failure path: the batch is drained from the queue before the write, so a failed batch is dropped and the page reloads from the DB. Edits pushed to the old batcher after that drain stay queued there, and its debounce can fire later against the destroyed boss. That would show a second "Save failed" popup and call `onFailed` again, bumping the shared `reloadToken` and reloading the new session. From reading only; not run. Cancel the old batcher's scope when the session is replaced.
- `editor/PageBatcher.runOneFlush` calls `GlobalPopupManager.showError` (suspend, unbuffered flow) while holding `flushMutex`, and calls `onFailed()` only after it returns. `showError` returns at once when nobody is collecting (the flow drops the value, see the `GlobalPopup.kt` entry), so recovery still runs, only without the popup. (An earlier version of this entry said recovery would hang and later flushes would wait on the mutex; that was wrong.)
- `editor/PageBatcher.debounceJob`: fixed 2026-11-19 — all reads/writes are guarded by `synchronized(debounceLock)`, and `armDebounce` cancels only the delay coroutine while running the flush in its own coroutine.
- `db/migrations/SchemaVersion`: every `updateOnce` step swallows its exceptions, and `MigrationManager` records the new version regardless.
  - V0 wraps `copyTable` and `dropTable` of `uncommitted_diffs` in one try/catch, so a failed copy skips the drop and nothing is destroyed (an earlier version of this list said it dropped anyway; that was wrong).
  - V1's repair wraps its copy/create the same way, so a failed repair is written to `key_value_storage` as success.
  - V0 also drops and recreates `key_value_storage` and copies rows back only if the read succeeded. A failed read is swallowed to null and every stored row is lost, `user_id` included. Whether `XEqualY("1", "1")` returns all rows depends on z_db and was not checked.
  - V0 is ancient; this matters only if someone reseeds a V0 fixture.
- `SchemaVersion.V2.updateOnce` (V2 to V3) drops `every_block_in_existence` and recreates it empty, but leaves `pages` and their blobs alone. The nav menu is built from the mirror (`Reads.getMenuPages`), so on a device that has data every existing page disappears from the menu while its blob and outbox rows stay, and `MirrorVsYrsCheck` flags every page. Accepted as pre-data (see `OUTSIDE_ANDROID_APP.md`); a rebuild-mirror-from-blobs step would make it safe.
- `db/migrations/MigrationManager.readCurrentVersion` reads the value with `row.cols.lastOrNull()`, and its `catch (e: Exception)` returns null for any failure, not only "table doesn't exist". `migrate` treats null as a fresh database and bootstraps LATEST, so a read error on a populated database would run the bootstrap against it (what that does to existing tables was not checked). Look the key up by column name and treat only a missing table or row as fresh.
- `db/migrations/MigrationManager.migrate`: if `updateOnce` returns the same version, the loop breaks silently, `writeVersion` records that old version, and the app runs on an old schema with no error. Throw instead.
- `components/GlobalPopup.kt`:
  - `MutableSharedFlow<Popup>()` has no replay and no buffer, and with no subscriber `emit` returns at once and the value is dropped. A popup requested before `GlobalPopup()` first composes, or while the activity is being recreated, is lost without a trace (Logcat has it in debug). (An earlier version of this entry said `show` / `showError` hang until the host collects; that was wrong.) `GlobalPopup()` sits in `MainContainer` above the `NavHost`, at the bottom of the screen with `Indefinite` duration, so an undismissed popup keeps covering the bottom of every screen across navigation (on NavPage, the "+ New Page" and "Database Inspector" buttons) until it is tapped.
  - `collectLatest` with `SnackbarDuration.Indefinite` means two back-to-back errors show only the second.
  - Info popups use `errorContainer` colours; only the "ERROR: " prefix differs.
  - Logcat lines are written only when `BuildConfig.DEBUG`.
- `MainPages/ViewPage/ViewPage.kt`: on load, an empty `rows` shows "Reload to try recovery" but there is no reload button. The user has to back out and reopen.
- `MainPages/ViewPage/ViewPage.kt`: `StorageAccess.setValue(StorageKey.CURRENT_DOCUMENT, pageId)` runs at the top of the load `LaunchedEffect`, outside the try/catch. If it throws, the exception escapes the effect (probably a crash) and `isLoading` is never cleared. It is a DB write in a transaction on every page open for a value nothing seen reads. Drop it (see the `CURRENT_DOCUMENT` entry below).
- FIXED 2026-11-19: `ViewPage.leavePage()` checks the `Result` of `session?.flush()`, guards against double-tap, and stays on the page (letting `onFailed` reload) if the flush fails. `onDispose` calls `OpenPageRegistry.unregisterAndClose(session)` which calls `PageBatcher.flushAndDestroyAsync` (marking `closing = true` so a leave-time flush error reports `"Save failed: ..."` without triggering a reload on a disposed page), destroys `BossOfYrs`, and destroys `PageBatcher`. (`my_yrs_lib.kt` `BossOfYrs` also registers an `UniffiLib.CLEANER`, and explicit `destroy()` releases native memory deterministically after flush.)
- `editor/PageSession.onDeleteBlock` returns silently for the title and for the only body block. The block menu's Del button is disabled in both cases (`canDelete`), so the user sees a greyed button, not a silent no-op. (An earlier version of this entry said Del did nothing without feedback; that was wrong.) The same guard exists twice (menu and session), and `OpsChecks.deleteRules` calls the session method directly.
- `MainPages/NewPagePopup.kt`: `LocalView.current` is read in the function body, outside `Dialog { }`, so `view.parent` is the activity's content view and not a `DialogWindowProvider`. The `as?` cast yields null, and by reading the code the `SOFT_INPUT_STATE_VISIBLE` fix never runs; only the delayed `requestFocus()` and `keyboardController?.show()` do any work. Not run on a device. Move the `LocalView` read and the window tweak inside the `Dialog` content. Also `onConfirm(pageName)` passes the name untrimmed.
- FIXED 2026-11-19: `NewPagePopup.kt` and `NavPage.kt` display creation/deletion errors inline inside the New Page and Delete Page dialogs (while still calling `GlobalPopupManager.showError` for debug logcat/e2e reporting) and disable buttons while an action is in flight. (Rename dialog was already removed from `NavPage.kt`.)
- `MainPages/NavPage.kt`: the Create, Rename and Delete confirm buttons have no in-flight guard, so a double tap on Create starts two `createNewPage` calls (serialised by `WriteLock`, but both run) and makes two pages. `NavPage` passes the New Page name untrimmed (Rename trims). From reading; not run.
- `MainPages/NavPage.kt` scroll-to-newest is timing-dependent. `scrollToNewest` is set before `refreshPages()` returns, so `LaunchedEffect(pages.size, scrollToNewest)` first animates to the last item of the old list and then clears the flag. If that finishes before the refreshed list arrives, the new page is never scrolled to; if the refresh arrives first, the effect restarts and works. For Rename it scrolls to the last row, not the renamed one. `refreshPages` also sets `isLoading = true`, which swaps the whole `LazyColumn` for a spinner, so the effect may be asked to scroll a list that is not composed at that moment. It also assumes the new page is last, but `getMenuPages` has no ORDER BY and `NavPage` does not sort. The e2e `create_page` leans on this with a 3 s wait. From reading; not run.

## Reachable in release builds

Context from `app/build.gradle.kts`: the release build type has no `signingConfig`, so `assembleRelease` gives an unsigned APK that cannot be installed as is. `isMinifyEnabled` is false and `rules.keep` is the unedited template, so turning R8 on would need keep rules for JNA and the uniffi bindings. `app/proguard-rules.pro` now exists (created empty, with a header comment saying what to add when minify is enabled) so the file reference in `proguardFiles` resolves.

- All dev routes in `MainActivity` (`test_results`, `admin_view/{pageId}`, `db_gui`, `schema_viewer`, `inspect_table/{tableName}`) are behind `BuildConfig.DEBUG`. They are unreachable in release.
- Every dev-facing button is behind `BuildConfig.DEBUG` in its host composable: the Developer rows (Dev Tools, Recovery, Database Inspector, Import / Export, Disabled Pages) in `SettingsPage`, and the Admin button in `ViewPage`'s top bar (`NavPage` no longer has per-row Admin or Rename buttons).
- `AdminViewOfPage`, `DbGui`, `InspectTable`, `SchemaGui` and the Tests package still compile into the release APK even though they can't be reached. Moving them to `app/src/debug/` would shrink the release APK; not done because it's a structural change and unreachable code is not a security issue.

## Dead, placeholder or unfinished

- `Kick.kt::kickSend` - see the sync section. Read 11-13: the body is empty. Callers: `createNewPage`, `renamePage`, `moveBlockToAnotherPage`, `disablePage` (only when it changed something) and `PageBatcher` after a successful flush. All call it after the commit, outside the transaction, so a real sender must not block there.
- `DevCheckRegistry.checks`: `client_vs_server` now reports `DevCheckStatus.SKIP` ("NOT IMPLEMENTED - reserved") instead of a fake `PASS` (2026-11-19).
- `CHECK_SYNC` debug broadcast works and nothing calls it. Keep or remove.
- `DbManager.addPage` and `DbManager.renamePage` are deprecated forwarders to `actions/createNewPage` / `renamePage`. `DbManager.deletePage` forwards to `hardDeletePage`. Remove them or finish the migration. `addPage` silently ignores its `isMainMenu` argument (`createNewPage` always makes a main-menu page). `deletePage` hard-deletes, the opposite of the nav "Delete" button's disable, so a caller trusting the name would destroy real data. A grep of `app/src` on 11-13 finds no caller of any of the three, so delete them.
- `ThreadUtils.kt` defines `doInBackground` and its alias `io`. A grep on 11-13 finds no caller of `doInBackground` other than `io`; a second grep for a call to `io(` finds only its definition, so both helpers are dead. The same file holds `LocalDbError`, which `DbManager` and `MigrationManager` use, so the file name hides it. Delete both helpers and move `LocalDbError` to its own file.
- `z/zndroid/DocEvents/` and `MainPages/ViewPage/helpers/` are empty folders.
- The Lab is not mounted. `MainActivity` wraps its content in `MainContainer` (which only adds `GlobalPopup`), not `LabContainer`, and nothing else seen creates one, so `LabNavigator`, the smart button, the undo bar, the selection trail and `ScrollExperiment` cannot be reached from the app. `LabContainer` lives in a file named `LabManager.kt`. If mounted as written, opening the scroll experiment would drop `content()` and with it the `NavHost` back stack. A grep of `app/src` on 11-13 finds `LabContainer` only at its definition and `LabNavigator` only inside `lab/core`, so it is confirmed unmounted. Mount it behind `BuildConfig.DEBUG`, or leave it parked, but the docs should not imply it is usable.
- What the experiments contain (read 11-13): `SelectionTrailOverlay` draws a fading cyan trail and selects nothing. It is a full-screen `Canvas` with `detectDragGestures` laid over the content, so by the Compose hit-test model it would take every touch and drag meant for the page underneath while Multi-Select is on (not run). `ScrollExperiment` is a separate page of 100 placeholder cards with a magenta trail and edge auto-scroll in the top and bottom 15 %; it is not connected to the selection overlay or to real blocks, and its own overlay also takes the drags, so only the edge scroll moves the list. `UndoRedoTopBar` is a mock: both arrows have empty click handlers, and it sets no status-bar inset, so under edge-to-edge it would sit under the status bar. No lab file imports production code, so the isolation rule in `AI_LAB_RULE.md` holds, and `MainActivity` does not import the lab.
- The "subtle slash" popup from `UX_INTENT.md` is not implemented; only the ghost text "Type '/' for commands..." exists.
- `StorageKey.CURRENT_DOCUMENT`: `ViewPage` sets it on every load and never clears it, and nothing reads it: a grep of `app/src` on 11-13 finds only the enum entry, `FastStorageKey.CURRENT_DOC` and that one `setValue`. Clear on leave or delete the key (and its `FastStorageKey.CURRENT_DOC` entry).
- `FastStorageKey.RefreshCondition` / `DropCondition` are placeholders; `FastStorage` is a plain `ConcurrentHashMap<StorageKey, String>` and reads neither. `FastStorage.drop` and `exists` are never called (a grep of `app/src` on 11-13 finds no caller). Delete them or use them.
- `Storage/StorageInitializer.kt` only ensures `user_id` (verified 11-13). It treats `RummageResult.Error` like `NotFound` and inserts a fresh UUID, so a read error tries to mint a new id (the insert then fails on the unique key if the old row exists, and the real error is lost). It also writes the literal key `"user_id"` instead of using `StorageKey.USER_ID`. `SESSION_ID` is written by `SessionManager`; `CURRENT_DOCUMENT` is written by `ViewPage` only (a grep of `app/src` on 11-13 finds no other use).
- `app/src/main/jniLibs/arm64-v8a/libwasm_streams-37aa923dbea26273.so`: `update.sh` neither copies nor removes it (its hashed-lib handling is `libmy_yrs_lib-*.so` only, deleted and then re-copied from the `client_table_blueprints` output), so it survives every update. It looks like a stray; check with `readelf -d` on the other `.so` files for a NEEDED entry before deleting. `libmy_yrs_lib-fb54020e9d9e412d.so` is expected (copied from the `client_table_blueprints` output).
- `update.sh` runs `rm -rf` on every binding folder (and the hashed `libmy_yrs_lib-*.so`) before it checks that any source file exists. With `set -e`, a missing build output exits after the delete and leaves the tree without bindings. The bindings are tracked in git (see the Git entry), so `git checkout -- app/src/main/jniLibs app/src/main/java` restores them, provided the last commit contains the working set. Check all sources first, then delete. Its "a change was made" report also does not hash the `libmy_yrs_lib-*.so` files.
- `build_and_install.sh` ends with `adb ... shell dumpsys package ... | grep -q ...` under `set -o pipefail`. `grep -q` exits at the first match; if `adb` is then killed by SIGPIPE the pipeline reports failure, and the script prints "BEGIN_TEST_TX is NOT registered" and exits 4 although the receiver is there. Intermittent and dependent on output size; from reading, not run. Capture the output into a variable first, then grep it.
- FIXED 2026-11-25: `../build_all_android.sh` builds all ZakkeN crates and `z_db` (if present at `/home/zakke/ProgStuff/z_db`), compiling both `arm64-v8a` and `x86_64`, then triggers `update.sh`. (2026-12-12: the `rapier2d_wrapper` step is gone with the crate.)
- FIXED 2026-11-25: Native libs now compile for both `arm64-v8a` and `x86_64` via `cargo ndk -t arm64-v8a -t x86_64`, and `update.sh` copies both architectures to `app/src/main/jniLibs/`. `build_and_install.sh` automatically selects a connected emulator when no physical phone is connected.

## Cleanups and naming

- `editor/PageSession::queueEmptyBody` ensures there is a body row (adds one only if the last row is the title). Rename to say that.
- `executor/Operations.kt::editBlockRequiresThreeDbInserts` does two updates and one insert. `insertPageRequiresThreeDbInserts` returns a `Result<Long>` (the title row id) that `createNewPage` ignores, and `insertBlockRowAndGetId` exists only for it.
- `Tests/OpsChecks.verifyMirrorAndOrder` is a plain function that calls `runBlocking` inside suspend code. Make it suspend. `withScratchPage` throws before its `try` if the new page is missing from the menu, which skips the cleanup.
- `actions/PageActions.renamePage` has a comment block that mixes the current note with an "Original comment" about a bug that no longer exists. Cut it to one paragraph.
- `editor/PageSession::onBackspaceAtStart` assumes the caller checked "collapsed selection, cursor at 0". Encode that in the name or check inside.
- `db/reads/Reads.kt` mixes error styles: most functions return `Result<T>`, but `isMainMenuPage` and `isPageDisabled` return `Boolean` and throw. Pick one.
- `db/reads/Reads.kt::isPageDisabled` is true only if some mirror block row of the page has `page_is_disabled = "true"`. A page with no mirror rows reads as enabled, and the answer comes from the mirror, not from `pages.page_is_disabled`. Since V6 the two are equivalent: `V5.updateOnce` wrote the page-level column from the same answer the mirror already held. `getMenuPages` has no ordering clause in its read (`NavPage` does not sort either, so the nav order is whatever z_db returns), and a page with no title row in the mirror is absent from the menu.
- `BlockMirrorRow.fracPosition` and `.pageIsDisabled` are read by no caller seen (PageSession ignores them). Confirm and drop.
- `protocol/SafeRowMapper.mapRow` defaults `skipId = true`. The two call sites seen (`MigrationManager.writeVersion`, `StorageInitializer`) pass it explicitly. Make it required or an enum. Separately, both overloads check the table definition against `expectedNames`, not the row: the `List<ColumnValue>` overload never looks at each value's own name, and the `Row` overload takes names from the definition by position. A row built in a different column order than its definition would pass.
- `NavPage.kt` has `private fun MenuPageRow.titleText(): String = title`, used once. Use `currentInfo.title`.
- `MainActivity` names the lambda parameter `title` for a page id (`onOpenPage = { title -> navigate("view_page/$title") }`). Rename to `pageId`.
- `ViewPage.kt` has four flush call sites (BackHandler, top-bar back, ON_STOP, onDispose). Fold into one `leavePage()`.
- `Tests/OpsChecks.kt`: `TextFieldValue` / `TextRange` are written fully qualified at six call sites; `PositionToInsert`, `getDiff`, `PendingFocus` imports and `val created` in `withScratchPage` are unused; `withScratchPage` returns `String?` that nobody uses.
- `Tests/MirrorVsYrsCheck`, `OutboxIntegrityCheck` and `OutboxReplayCheck` start with `if (DbManager.executeNative { }.isFailure)` as a "DB ready?" check and return a pass ("Skipped (DB not ready)") if it fails. `awaitReady()` in a try says it plainly, and a skip that reports green hides a DB that never came up.
- `WriteLock` is not re-entrant and nothing enforces it; taking it twice deadlocks. Same on web. Not a bug, a footgun.
- Git (checked 11-13): the repo root is above `android_app` (probably `ZakkeN`). `app/.gitignore` is just `/build`. The arm64 `.so` files in `jniLibs`, including the stray `libwasm_streams-37aa923dbea26273.so`, and the generated Kotlin under `rustlib/` are tracked (the `com/z_db` and `uniffi` folders were not listed; the command only asked about `jniLibs` and `rustlib`). At that point only the docs were modified, so the tracked bindings matched the working tree. Every `update.sh` run therefore rewrites tracked binaries and shows up as a diff, and a failed run can be undone with `git checkout -- app/src/main/jniLibs app/src/main/java`. `.kotlin/` and `.artifacts/` do not show as untracked, so something ignores them (not found in the two `.gitignore` files read).
- `android_e2e/.gitignore` ignores `artifacts/`, `ip.env`, `.device_addr`, `.venv` and `.env*`. Nothing to change.
- `app/build.gradle.kts` hard-codes `net.java.dev.jna:jna:5.16.0@aar`, while `gradle/libs.versions.toml` defines `jna = "5.19.1"` and a `jna` library entry that nothing uses. Use the catalog entry or delete it, and check which JNA version the generated uniffi Kotlin expects. Other catalog versions: AGP 9.3.3, Kotlin 2.2.10, Compose BOM 2026.02.01, navigation-compose 2.10.0.
- STALE since 2026-11-20 (Theme.kt now always uses the lab's dark palette and ignores dynamicColor; the unused Color.kt constants remain): `ui/theme/Theme.kt`: `dynamicColor` defaults to `true`, `MainActivity` passes no arguments, and `minSdk` 31 equals the `Build.VERSION_CODES.S` check, so the dynamic branch is always taken. `DarkColorScheme`, `LightColorScheme` and the purple/pink constants in `Color.kt` are never used, and every colour in the app, including the error-container colours of the popups, comes from each phone's wallpaper.
- `ui/theme/Type.kt` overrides only `bodyLarge`; every other style is the Material default (`EditableBlock` uses `headlineMedium` for titles). `res/values/colors.xml` holds seven template colours (`purple_200` and so on) that nothing references. `res/values/themes.xml` has parent `android:Theme.Material.Light.NoActionBar`, a light platform theme with no night variant, so the window behind Compose, including the system splash window, is light even when the phone is in dark mode: a white flash on cold start, from reading, not run.
- `res/values/strings.xml` holds only `app_name`. Every other UI string is hard-coded in Kotlin, and the e2e helpers match those literals ("+ New Page", "Delete Page", "Run all checks" and so on). Moving them to string resources is fine as long as the English text stays identical.
- PARTIALLY FIXED 2026-11-19: `ViewPage.kt` (`LazyColumn` and load-error fallback `Column`) now applies `.padding(innerPadding).consumeWindowInsets(innerPadding).imePadding()`, and `GlobalPopup.kt` (`SnackbarHost`) applies `.consumeWindowInsets(WindowInsets.navigationBars).imePadding()`, so the editor list and snackbars resize above the IME without double-counting the navigation bar. Still open: `InspectTable`'s insert form is a non-scrolling `Column`, so with an 8-column table the Insert button can still run off screen.

## Positional column reads (docs claim there are none)

These read by column position and would silently misread after a schema change:

- `Storage/StorageAccess.rummage_in_storage`: `row.cols.lastOrNull()`. `KeyValueStorageTableSchema.value` exists and should be used.
- `db/migrations/MigrationManager.readCurrentVersion`: same pattern.
- `DbManager.updatePageSnapshot` reads the full `pages` row and takes column 0 as the internal id (a grep on 11-13 finds no caller, so it is dead code; delete it). `deleteRowsByColumn` requests only `id`, so its `firstOrNull` is safe.
- `SchemaVersion.V0.updateOnce`: `cols.getOrNull(0)` / `getOrNull(1)` (acceptable: frozen history).
- `Tests/CheckIfTablesInSync.checkPageSync`: reads the page blob at `pageRow.cols.getOrNull(2)` by position. The block id and content columns are found by name through `checkTable`, but a -1 from `indexOfFirst` is not handled (`getOrNull(-1)` is null, so every row maps to the key "" and they collapse into one).
- `Tests/MirrorVsYrsCheck` (`pageIdIdx = 1`) and `Tests/OutboxIntegrityCheck` / `OutboxReplayCheck` (`cols.getOrNull(1)`) all read `page_id` from `getPages()` rows by position. The two outbox checks also index `love_letter_sketch`, `snapshot_of_edit` and `id` by position in their own `columnsToRead` lists, which is consistent only if the read returns columns in the requested order. A `getAllPageIds()` in `Reads.kt` would remove the first three.
- `InspectTable.kt`: delete reads `row.cols.firstOrNull()` as the id. (Insert is by column name, so column order does not matter.)
- `TestTransactionReceiver` (CHECK_SYNC branch): the title-to-pageId lookup finds the column indexes by name through `checkTable`, but filters `is_title` in Kotlin and takes `firstOrNull`, so two pages with the same title resolve to whichever row comes first. The `?: 1` / `?: 5` fallbacks only fire when `checkTable` itself fails, not when `indexOfFirst` returns -1 (then `getOrNull(-1)` is null, nothing matches, and the raw title is used as the page id).

## Test quality

- `Tests/OpsChecks.moveCrossPage` deletes the block from the source page (`onDeleteBlock(1)`), which is refused for a title + one body page, so the block is still there when `moveBlockToAnotherPage` runs. It only asserts the call returned Ok. It never checks the block left the source or appeared in the target, and would pass if the move did nothing. Fix the check or remove the `ops.move_cross_page` row.
- `Tests/OpsChecks.deleteRules` calls `onDeleteBlock(0)` and `onDeleteBlock(1)`, which hit the early returns. It proves the guards exist, not that they work.
- `Tests/OpsChecks.unicodeEdit` exists but is not in `DevCheckRegistry.checks` (matches the known bug in `SHARED_MEMORY.md`). Keep it as the reproduction.
- `Tests/MigrationTest` only exercises a fresh bootstrap. A new temp database has no `schema_version` row, so `MigrationManager.migrate` bootstraps LATEST directly and the `updateOnce` walk (V0 to V3) never runs, although the pass message says the "walk-loop completed perfectly". No migration of existing data is tested anywhere. It checks the version number and that seven table names exist, not their columns, and reads the version row by `cols.lastOrNull()` (positional). It also calls `assertLatestMatchesBlueprints` again, which `schema.blueprints` already does. Fix: seed a temp DB at each older version and assert it walks to LATEST.
- `Tests/TransactionTest` (rollback, re-entrancy, persistence) is not in `DevCheckRegistry.checks`, and the only other list of tests, `RegisterTests`, does not exist, so it never runs (other references to the class were not grepped). It is the only test of the behaviour `OUTSIDE_ANDROID_APP.md` says must not change. If registered, its success half commits `transaction_test_<uuid>` and `..._nested` rows into `key_value_storage` and nothing deletes them, and it reads the value at `cols.getOrNull(1)` by position.
- `Tests/MirrorVsYrsCheck`: the active/disabled failure fires when `isPageActive == page_is_disabled` (they must be opposite), but the message only prints the two values and not the expectation.
- `Tests/OutboxReplayCheck` (rewritten 2026-11-19): skips when the outbox is empty or when no page retains its `CreateNewPage` genesis letter; otherwise replays each replayable page from its `CreateNewPage` snapshot plus later page letters in `id ASC` order and reports decode failures / null columns as failures.
- `Tests/CheckIfTablesInSync` (used by `AdminViewOfPage` and CHECK_SYNC) compares text per block id only. It ignores order (`frac_position`), `is_title` and `page_is_disabled`, so a page with wrong order or flags shows SYNCED. A null page blob is treated as zero CRDT blocks, not as an error.
- `SchemaVersion.assertLatestMatchesBlueprints` compares against `Version1.logsColumns()` (six non-id columns), so it passes while `AI_READ_THIS.md` described eight. That kind of doc drift is not caught by any test.
- `Tests/ExpectedSchema.schemaVersion = 3` is a hardcoded literal, separate from `SchemaVersion.LATEST.version`. Bumping LATEST does not update it. Nothing reads it: a grep of `app/src` on 11-13 finds only the definition. Delete it, or make `SchemaSyncTest` compare it with `SchemaVersion.LATEST.version`.
- `Tests/SchemaSyncTest` checks five tables; `logs` and `incoming_love_letters` are in `ExpectedSchema` but not in its blueprint map. Its device check only asks that every blueprint column name exists in the live table: no types, no extra columns, no order. A failed `checkTable` becomes a warning and the test still passes ("DB check was skipped").
- `androidTest/SchemaSyncVerification` is the only instrumented test that touches the app (`ExampleInstrumentedTest` only checks the package name). It calls `DbManager.init(context)` itself, but instrumentation runs inside the app process, where `MainApplication.onCreate` is already running `DbManager.init` on IO. `init` checks `db == null` without a lock, so both can open `my_database.db` and run `MigrationManager.migrate` at once. It covers only `SchemaSyncTest`, so the limits above apply. `./gradlew connectedCheck` also uninstalls the app and the test APK when it finishes (the Android Gradle plugin default), which deletes the app's data on the phone and leaves the e2e harness with nothing installed until `build_and_install.sh` runs again. From reading and the plugin default, not run.
- `src/test/.../BuildVerificationTest` runs `RegisterTests.allTests` on the host JVM. `RegisterTests` is defined nowhere: `AppTest.kt` holds only `TestResult` and `AppTest`, and a grep of `app/src` on 11-13 finds the name only at this one use. The `src/test` source set therefore does not compile, so `./gradlew test` fails before running anything, `ExampleUnitTest` included. `assembleDebug` does not compile it, so nobody has hit this. Add a `RegisterTests` object listing the `AppTest` classes, or delete the test (`AppTest.kt` mentions an `InternalAppTests` system; no such file is in the tree). Once it compiles, native-library tests skip on the host and `SchemaCanaryTest` runs. `BuildVerificationTest` catches only `UnsatisfiedLinkError` and `Exception`, so another `Error` (such as `NoClassDefFoundError`) would fail the whole test class instead of skipping. Unit tests run under `./gradlew test`, not `assembleDebug`, so `build_and_install.sh` never runs it, although its doc comment says "during the Gradle build".
- `SchemaVersion.assertLatestMatchesBlueprints` returns silently if `newTablePages()` throws (`catch (e: Throwable) { return }`). Wherever the native libs can't load (a JVM unit test, probably `BuildVerificationTest`, not read) it checks nothing and passes. It also compares only the seven tables it lists, so a table added in Rust is not noticed.

## Dev tool screens

- `SchemaGui.kt` hardcodes five tables. `logs` and `incoming_love_letters` are missing. Drive the list from `DbManager.listTables()` plus `checkTable`.
- `Tests/DevToolsPage.kt`: a check card's `onClick` runs the check when nothing is running and toggles the detail only while a run is in progress. After a run, tapping a failed card re-runs it, and the failure detail is nearly impossible to open. The `test_dev_checks.py` docstring says to "expand the card". Logcat is the only other place the detail appears: the `st=... stack=` line (first 1500 chars). The `detail=` field on the main `DevCheck` line holds the check's one-line message, not its detail. Fix: tap toggles the detail, a separate control runs.
- `Tests/DevToolsPage.kt`: `runAll` and `launchCheck` clear `isRunning` only at the end, with no try/finally. `DevCheckRegistry.runOne` catches `Exception` only, so an `Error` (for example `UnsatisfiedLinkError` or `NoClassDefFoundError` from a native call) escapes. It is uncaught in the page's coroutine scope, which probably crashes the app; either way no summary line is logged and the e2e run waits the full 180 s. The same `catch` also turns a `CancellationException` (leaving the page mid-check) into a FAIL result. "Wipe all page data" and "Seed three pages" run on one tap with no confirmation and show no result: `Actions.wipeAllPageData` and `seedThreePages` return a `DevCheckResult` that `DevToolsPage` discards, so a failure appears nowhere (success logs under tag `DevAction`, failure logs nothing).
- `Tests/Actions.wipeAllPageData` deletes `pages` first, then `every_block_in_existence` and `backlinks`, whose foreign keys point at `pages`. If z_db enforces foreign keys, parent-first order would fail inside the transaction (not checked). It takes no `WriteLock` and leaves `logs`, `incoming_love_letters` and `key_value_storage` alone, so `user_id` and the session counter survive (probably intended).
- `InspectTable.kt` writes bypass `WriteLock`. Dev-only, low priority. Insert writes `Col.Text` for every column that is not INTEGER or REAL, BLOB columns included, and inserts and deletes go straight to the mirror tables, so one bad row can desync the mirror from yrs or the outbox. Reachable in release (see above).

## Different shape from web, not necessarily wrong

Called out so nobody "fixes" them into breaking:

- `PageBatcher` on Android is one class with its own debounce timer, mutex and queue. Web has a `BatcherHandle` plus a run-loop task.
- `DbManager` uses `DbTransactionElement` in the coroutine context for re-entrancy. Web uses `WriteLock` + `run_exclusive`.
- Android batches Delete and Move in the same queue as Edit and Add (see `INVENTED_ON_ANDROID.md`).

## E2E harness (outside this tree)

Checked 2026-11-13 against everything in `android_e2e/` except the helper scripts (`pair-device.sh`, `update-phone-ip.sh`). The labels the helpers hard-code were checked against the app as well (last bullet).

- Matches the docs: three test files (`test_dev_checks`, `test_multiple_blocks`, `test_page_lifecycle`); one session-scoped Appium session and one external transaction (`BEGIN_TEST_TX` / `END_TEST_TX_ROLLBACK`, rolled back at teardown); an autouse fixture that calls `run.before_test()` before every test; the runner neither builds nor installs, and refuses emulators and more than one device; the action names and the `-> OK` / `-> FAIL` / `threw` logcat lines match `TestTransactionReceiver`; the finish notification action matches `TestNotificationReceiver`.
- `README.md` tells the reader to copy `tests/test_page_persistence.py`, which does not exist. Point it at a real test.
- The transaction is opened only `if serial:`, and `DEVICE_SERIAL` is set by `run-ui-tests.sh`. Running `pytest` by hand without it runs every test against the real DB with no rollback.
- Setup sweeps `__AI_AUTOTEST__` pages with `flows.cleanup_test_pages` before the transaction opens, commented as "a real delete". It clicks each row's "Delete" button and confirms the "Delete Page" dialog, which now only disables the page (`UX_INTENT.md`). Leftover test pages are hidden but their blob, mirror and outbox rows stay forever. The sweep only finds pages the nav still shows, and a failure is swallowed (`except Exception: pass`). Pages from normal runs are rolled back, so this only matters for leftovers from runs before the transaction harness existed.
- `pytest.ini` has `-x`: the first failing test stops the run and later tests do not execute.
- If `BEGIN_TEST_TX` does not report OK within 20 s, setup fails with a RuntimeError and the report says so. `OUTSIDE_ANDROID_APP.md` says removing the receiver "breaks the harness silently"; it fails loudly, after the wait.
- A failed run force-stops the app, which also ends any transaction left open.
- `requirements.txt` has two unpinned lines (`Appium-Python-Client>=3.0.0`, `pytest>=7.0.0`). The Appium server and the uiautomator2 driver are installed globally by hand (`README.md`), so nothing records which versions a green run used.
- Phone connection: `run-ui-tests.sh` reads `ip.env` (`PHONE_IP`, `PHONE_PORT`) by `source`, and `pair-device.sh` and `update-phone-ip.sh` write it. `README.md` mentions none of the three and says only "connect the phone". `.device_addr` sits in the folder and is git-ignored, but none of the three scripts or `conftest.py` refer to it (probably left over from an older version). `update-phone-ip.sh` auto-detects only a device whose serial ends in `:<port>`; a phone connected through mDNS has a serial like `adb-<id>._adb-tls-connect._tcp`, so in that case it falls through to arguments or a prompt. Both scripts are interactive. From reading; not run.
- `flows.run_all_dev_checks` collects failures with `id=(\S+) status=FAIL detail=(.*)`. That `detail=` is the check's one-line message (first 200 chars). The real detail (`errorContext`, such as the list of problems from `MirrorVsYrsCheck`) is on a separate `id=... st=FAIL stack=...` line (first 1500 chars) that the regex does not match. A failed `test_dev_checks` therefore reports "N problem(s) across M page(s)" without the problems. Read them with `adb logcat -d -s DevCheck:V`; the on-screen card is nearly unreachable (see Dev tool screens).
- `runner.step` fails a step if any logcat line with tag `GlobalPopup` appears during it. `show` logs with that tag too (`OUTSIDE_ANDROID_APP.md`), so an informational popup fails the e2e step, not only `showError`.
- `logcat.txt` holds only what logcat contains after the last step's `logcat -c`, plus teardown. `conftest` stores a 5000-line `dump_logcat` in `recorder.logcat_text`, but nothing writes it to disk, so `finalize` writes a plain `logcat -d` instead. `README.md` says it is the buffer at the end of the run; it is only the tail.
- Waits are short: `ui.DEFAULT_TIMEOUT` is 3 s and `flows.WAIT` is the same value, so most finds give up after 3 s. Longer waits are explicit (15 s for the New Page dialog, 180 s for dev checks).
- Not called by the three tests, `conftest` or other support files: `flows.rename_page`, `flows.delete_page`, `ui.get_popup_message`, `ui.dismiss_popup`, `ui.popup_present`, `ui.press_move_home`, `runner.restart_app_and_wait`. `assert_sync` is also unused (known).
- `runner._logcat_read_quiet` filters on tags `EditBlockExec`, `OpsCreateAndRename` and `RenamePage`. A grep of `app/src` on 11-13 finds no string literal with any of them, so those filters capture nothing and the useful ones are `GlobalPopup`, `DevCheck` and `AndroidRuntime`. `_interesting` has the same dead branches. Drop them, or log under those tags again.
- `docs/FORME.txt` holds two Logcat filters, `tag:GlobalPopup level:ERROR` and `tag:AndroidRuntime level:ERROR`. The harness fails on any `GlobalPopup` line, info included, so the first filter hides popups that fail a run. Use `tag:GlobalPopup` alone and add `tag:DevCheck`.
- The finish notification needs the runtime `POST_NOTIFICATIONS` grant on Android 13+. The debug manifest declares the permission, but nothing in the app or in `run-ui-tests.sh` requests or grants it, and `NotificationManager.notify` without it does not throw, so `TestNotificationReceiver` logs "notified" while nothing shows. Grant it once with `adb shell pm grant z.zndroid android.permission.POST_NOTIFICATIONS`. Not checked on a device.
- Both debug receivers are `exported="true"` with no permission. Debug builds only, but any app on the phone can send `BEGIN_TEST_TX`, and while that transaction is open nothing the app writes is committed.
- The helpers hard-code app labels: "+ New Page", "New Page", "Create", "Rename Page", "Delete Page", the "Admin" / "Rename" / "Delete" row buttons, "Dev Tools", "Run all checks", "←", "Dismiss" (the snackbar action) and the "ERROR: " prefix. `NewPagePopup` matches "New Page" and "Create"; the rest were checked on 11-13 against `NavPage`, `DevToolsPage` and `GlobalPopup` and all match (Dev Tools has its own "Run all checks" button and its own "←" back; the snackbar action is "Dismiss"; error popups carry the "ERROR: " prefix).

## Docs status (2026-11-13)

- Updated this pass: `AI_READ_THIS.md`, `SHARED_MEMORY.md`, `UX_INTENT.md`, `INVENTED_ON_ANDROID.md`, `IMPLEMENTATION_PLAN.md` (marked historical), `OUTSIDE_ANDROID_APP.md` (stale banner and a few corrections; the bulk is a dated changelog and was left as is).
- `android_port_of_feel_labs.md` was a plan for a different project and was moved to `zakken_spikes/messing_around/`.
- `IMPLEMENTATION_PLAN.md` carries a historical banner, but its body still tells an AI to request approvals up front, run the build itself and never ask the human, which contradicts how you work. If an AI is ever pointed at `docs/` as a whole, move the file out (for example next to `android_port_of_feel_labs.md`) or delete it.
- `OUTSIDE_ANDROID_APP.md` is still mostly a dated changelog under a banner. Splitting it into "constraints that still hold" and a history file was not done.
- The e2e harness sections of the docs were checked against the harness on 11-13. Nothing is left unchecked there except the two helper scripts.
- Second pass 2026-11-13 re-read: `MigrationManager`, `Version0-2`, `StorageInitializer`, `FastStorage`, both debug receivers, `AdminViewOfPage`, `DbGui`, `InspectTable`, `SchemaGui`, `CheckIfTablesInSync`, the three Check files, `ExpectedSchema`, `SchemaCanaryTest`, `SafeRowMapper`, `WriteLock`, `LogDateHelpers`, `ViewPageLogs`, `NewPagePopup`, `update.sh`. Third pass 2026-11-13: `SchemaVersion.kt`, `TableDescriptors.kt`, `Reads.kt`, `UX_INTENT.md`. Fourth pass: `StorageKey`, `FastStorageKey`, `StorageAccess`, `SessionManager`, `ViewPage`. Not checked: whether anything outside those files calls `FastStorage.drop` / `exists` or reads `CURRENT_DOCUMENT`; settled by the terminal grep in the seventh pass.
- Fifth pass: `android_e2e/{README.md,conftest.py,pytest.ini,run-ui-tests.sh}` and `editor/PageSession.kt`. `PageSession`'s behaviour matches `UX_INTENT.md` (Enter, Backspace, Del, move, arrows).
- Sixth pass: `android_e2e/tests/*`, `android_e2e/support/*`, `editor/PageBatcher.kt`, and `AI_READ_THIS.md` re-read against the code. The fifth-pass `ViewPage` / `closeAndFlush` entry was wrong and is corrected.
- Seventh pass 2026-11-13: `NavPage`, `DevToolsPage`, `GlobalPopup`, `SchemaSyncTest`, `SessionMonotonicityTest`, `BuildVerificationTest`, plus a terminal grep of `app/src` for `FastStorage.drop` / `exists`, `CURRENT_DOC` and the three runner log tags. Those six were read in the eighth pass.
- Eighth pass 2026-11-13: `AppTest.kt`, `DevCheck.kt`, `DevCheckRegistry.kt`, `MigrationTest.kt`, `TransactionTest.kt`, `Actions.kt`, plus a terminal grep of `app/src` for `SESSION_ID`, `schemaVersion`, `RegisterTests` and `incrementAndStore` (callers of `incrementAndStore`: `SessionManager.initialize` and `MainActivity.kt` line 32 only).
- Ninth pass 2026-11-13: `SHARED_MEMORY.md`, `INVENTED_ON_ANDROID.md`, `DbManager`, `Logger`, `LogEntry`, `MainActivity`, `MainApplication`, `EditableBlock`, `PageActions`, `MoveBlock`, `Operations`, `TableWrites`, `OpsChecks`. This pass corrected four earlier entries (GlobalPopup emit, the PageBatcher mutex claim, the block menu Del claim, and how likely the Logger ThreadLocal problem is).
- Tenth pass 2026-11-13: `ThreadUtils.kt`, `MainContainer`, `app/build.gradle.kts`, both manifests, `rules.keep`, `build_and_install.sh`, `../build_all_android.sh`, `androidTest/*`, `ExampleUnitTest`, `AI_LAB_RULE.md`, `FORME.txt`, `IMPLEMENTATION_PLAN.md`, `LabManager`, `LabNavigator`, plus a terminal grep for callers of `updatePageSnapshot`, the `DbManager` forwarders, `doInBackground`, `Logger.i/w/e`, `hardDeletePage`, `LogDateHelpers` and `ViewPageLogs`. Corrected: the Logger ThreadLocal problem is latent. Everything it listed as unread was read in the eleventh pass, except as noted there.
- Eleventh pass 2026-11-13: `lab/experiments/*`, `res/xml/*`, `res/values/strings.xml`, `ui/theme/Theme.kt`, `settings.gradle.kts`, the root `build.gradle.kts`, `gradle.properties`, `gradle/libs.versions.toml`, plus a terminal grep for `LabContainer`, `LabNavigator`, `Logger.log(` and `io(`. Read in the twelfth pass: `ui/theme/Color.kt`, `ui/theme/Type.kt`, `res/values/colors.xml`, `res/values/themes.xml`, `actions/Kick.kt`, `Storage/RummageResult.kt`, `requirements.txt`, `pair-device.sh`, `update-phone-ip.sh`. Still unread: the launcher drawables, `gradlew`, `local.properties` and the generated bindings. `app/proguard-rules.pro` is named in the release build type and a listing of `app/` on 11-13 confirms it does not exist; with `isMinifyEnabled = false` Gradle does not read it, so the build works, but turning minify on would fail until the file exists.
- Twelfth pass 2026-11-13: the files listed above. Thirteenth pass 2026-11-13: the grep for `imePadding` / `WindowInsets` / `windowSoftInputMode` (it settles the keyboard-inset entry in "Cleanups and naming": no inset handling exists; whether the keyboard really covers the page was not tried on a device), `android_app/.gitignore`, `android_e2e/.gitignore` and a listing of `app/`. The audit is finished apart from the files in the eleventh-pass line.
- Not read as of the ninth pass (all read since, except as listed in the eleventh pass): `ThreadUtils.kt`, `components/MainContainer.kt`, `lab/*`, `app/build.gradle.kts`, both manifests, `keepRules/rules.keep`, `build_and_install.sh`, `build_all_android.sh`, `androidTest/*`, `test/ExampleUnitTest.kt`, `ui/theme/*`, `AI_LAB_RULE.md`, `FORME.txt`, `IMPLEMENTATION_PLAN.md`. The `minSdk` / `compileSdk` figures and the `build_and_install.sh` behaviour quoted in `AI_READ_THIS.md` come from the earlier pass.

## 2026-11-25 backlinks CRDT table removed

Following web commit 8ae8ab9b. Physical `backlinks` table gone (dropped on V4 → V5 migration). `BacklinksTableSchema` deleted. `schema_drift_detector/src/registry.rs` Entry removed. Recovery / hardDelete / wipeAllPageData no longer reference the table.

Cosmetic leftovers, not fixed:
- (Deleted 2026-12-18) `SchemaVersion.kt`'s unused `V5_FROZEN_TABLES`.
- `Recovery.kt` KDoc for `LOCAL_DATA_TABLES` still mentions "and backlinks". Stale comment only.
- `DbManager.hardDeletePage` docstring still mentions "backlinks in both directions". Stale comment only.
- `Tests/MigrationTest.kt:98` still has `"backlinks"` in a list-of-tables assertion. Needs verification: if the assertion is about V0's end state, it belongs. If it's about V5's, it needs the entry removed. Not resolved.

## 2026-11-25 special menu: FTS5 parity with web

FIXED 2026-11-25: Android now mirrors web's `search.rs` directly. Queries with words ≥ 3 chars use `DbManager.searchFts5` backed by `fts5_every_block_in_existence` (created and maintained via `StorageInitializer`), and shorter queries use the substring fallback.

## 2026-11-25 CM6 editor: bugs found on device (FIXED 2026-11-30, see the section below)

Two device-run bugs after the CM6 port. Documented here, not chased. Both are new (no web equivalent), so they're not imported web bugs.

### "save failed couldn't remove 3 items from an array" during fast split or merge

Reproducer: type a few chars, then Enter in the middle of the block, or Backspace at position 0, quickly — before the 500 ms batcher debounce has flushed. `PageBatcher.writeBatch` fails, popup shows `Save failed: ...`, page reloads.

Likely cause, from reading (not confirmed): `combineGetdiffResults` in `text_diff` composes a chain like `[Insert("def", 3), Delete("def", 3)]` on a block that is being deleted in the same batch. If the composition produces `Delete("def", 3)` without the prior insert being honoured, `yrs` tries to remove 3 items at position 3 in a shorter text and throws. The `combineGetdiffResults` composition of adjacent insert-then-delete at the same positions is the suspect; a stray native yrs array mutate is the observed effect.

Not confirmed because:
- The batch is drained before the write (see `PageBatcher.runOneFlush`), so the failed batch is lost and the page reloads.

How to investigate (for a future AI with zero context):
1. Locate every `combineGetdiffResults` call: `grep -rn "combineGetdiffResults" /home/zakke/ProgStuff/ZakkeN/android_app/app/src/main/java/z/zndroid`. Only `PageBatcher.writeBatch` calls it today. The copy in `text_diff` Rust is the algorithm source.
2. Add a temporary log inside `PageBatcher.writeBatch` right before `combineGetdiffResults`: print `blockId` and each `DiffResult` variant in that block's run, in order. Reproduce the crash, read the logcat with `adb logcat -s PageBatcher:V`. The sequence that precedes the exception is the one to reason about.
3. Build a headless reproducer: a `DevCheck` that does `session.onInput(idx, TextFieldValue("abc"))` then `session.onEnter(idx, 1)` in immediate succession, then forces `session.flush()`. If that throws inside `combineGetdiffResults` / `yrs`, the bug is in the batcher or the diff composition, not in CM6. If it passes, CM6 is producing diffs the headless path doesn't; compare the two.
4. The stale-flag interplay to watch for: `PageBatcher` squashes edits across entries by grouping with `groupBy` on `blockId`, then `combineGetdiffResults` on each group. A `Delete` composition that assumes a prior `Insert` was applied cannot safely cross a structural op that has already been flushed. If the sequence within a run is `Insert("def", 3)` then `Delete("def", 3)` at the same position without an intervening state change, the combined diff should collapse to `NoDiff`, not to `Delete("def", 3)`. Anything that emits the latter against a text shorter than 3+3 chars is the bug.

### Caret jumps to wrong location for a split second after a split

Reproducer: press Enter in the middle of a block, watch the caret. It lands at the split point briefly, then snaps to its final position.

Likely cause, from reading: `pendingFocus` sets the selection on Main via `Cm.setSelection` + `Cm.focusKeepCaret`. `EditableBlock` also calls `webView.requestFocus()` (added 2026-11-25, in the `LaunchedEffect(session.pendingFocus.value)`). `requestFocus()` on a WebView does its own caret placement (usually position 0 or last-known), which briefly overrides the CM selection until `Cm.setSelection` lands. The one-frame flash is between the two.

Not chased. Fix likely means calling `Cm.setSelection` first, then `requestFocus`, or skipping `requestFocus` when CM already has DOM focus (`cm.isReady` + a JS-side "is focused" check).

## 2026-11-30 emulator and cross-client e2e

- The emulator exists and the app launches on it. Verified only: process alive, no UnsatisfiedLinkError, connect/login/get-pages/get-unsent-letters reached a live server. Not verified on the emulator: the rest of the sync paths, drift/reconcile, wipe, and `./gradlew test`.
- `./gradlew :app:compileReleaseKotlin` has not been run since the release `ServerUrlOverride.kt` stub was added (`build_and_install.sh` builds debug only).
- `android_e2e/run-ui-tests.sh` still refuses emulators in three places and demands exactly one device. The cross-client suite will not use it; see `ZakkeN/nov30_handoff_current.md`.
- Without a URL override, an emulator launch dials `BuildConfig.SERVER_URL_DEFAULT` (LAN IP, port 3000) and can register a test user on a running dev server.

## 2026-11-30 CM6 editor: both device bugs fixed

Both 2026-11-25 entries above are resolved.

### "save failed couldn't remove 3 items from an array" — FIXED

Root cause was not `combineGetdiffResults`. It was `PageSession.onBackspaceAtStart`'s merge branch:

```kotlin
above.textFieldValue = above.textFieldValue.copy(text = combined, ...)
batcher.pushEdit(above.blockId, computeDiff(above.textFieldValue.text, combined))
```

The row's text was mutated to `combined` before the diff was computed, so `computeDiff(combined, combined)` returned `NoDiff` and the merged text never reached the boss. Subsequent edits to the merged block emitted diffs against text the boss didn't have; yrs refused the removal with "couldn't remove N items from an array". The "fast" qualifier was coincidence: a merge typed normally and then edited again later triggers the same throw.

Fixed by computing the diff against the pre-mutation `aboveOld` before assigning. `PageSession.kt` has an inline comment pointing back here.

The old guess (combineGetdiffResults deleting what it hasn't inserted) was wrong. Do not look there again unless a fresh reproducer shows a divergent compose result.

### Caret jumps to wrong location for a split second after a split — FIXED

Cause was the ordering in the old `pendingFocus` effect: `webView.requestFocus()` ran before `Cm.setSelection`. Android's WebView places its own caret on focus gain, then our `Cm.setSelection` landed a frame later — the flash was between the two. The ordering rule still holds; it now lives in `page_input_executor/PlaceCaretInBlockOnceItsEditorIsReady.kt`, which sets the selection, then focuses, then reads the selection back.

Fixed by reordering: `Cm.setSelection` + `Cm.focusKeepCaret` first, then `webView.requestFocus()` / `requestFocusFromTouch()`. The WebView landing after CM has focus doesn't override anything.

Both fixes are compile-checked. Not yet verified on device in this session.

## 2026-11-30 computeDiff removed

`PageSession.computeDiff` was a hand-rolled code-point prefix/suffix differ with a self-check fallback: it called `text_diff.getDiff`, applied the result back to the old text, and only built its own diff if the check failed. It existed because `getDiff` used to emit `Insert`/`Delete` where `Replace` was correct on unequal-length replacements (fixed in Rust on 2026-11-30, tests `replacing_a_selection_with_shorter_text_keeps_the_typed_text` and `replacing_a_selection_with_longer_text_deletes_the_selection` in `text_diff/src/diff_logic.rs`).

Removed 2026-11-30. `PageSession` now calls `getDiff` directly in all four call sites (`onInput`, `onEnter`, `onMultiLineInput`, `onBackspaceAtStart`). Rule: a `getDiff` bug is fixed in `text_diff`, not worked around on a client.

Not verified on device since the swap; compile-only. Editor actions to check after next device run: typing, splitting, backspace merge, multi-line paste, renaming a page.

## 2026-11-30 unresolved

- **`buildImportPage` is not in Android's UniFFI bindings.** Rust has it (`cqrs_state_synchronization/data_builder_for_operations_that_need_to_be_correct/src/import_page.rs`), but the Kotlin generated bindings under `rustlib/` do not include it. `Importer.kt` reconstructs the same plan from `freezeDoc` + `boss.snapshot()` + `buildMergeNewPage` — the two produce identical plans in Rust, so the result is the same. If a future `update.sh` picks up the binding, the import path can drop the reconstruction.
- **`ImportExportPage` is debug-only.** `MainActivity` gates the `import_export` route behind `BuildConfig.DEBUG` and `SettingsPage` hard-codes the row in the Developer section. Shipping to release needs both moved.
- **Import on device is untested.** Compile and app launch are verified; the SAF picker flow, JSON round-trip, and the post-import `needsReconcile` banner all run through code that has no test coverage. First device run of Import / Export should:
  1. Create a page, put text in it, Export to a known file path.
  2. Verify the file exists and parses (`json_pp` or `python3 -m json.tool` on the PC).
  3. Import the same file back: expect "Imported N page(s)", the "out of sync" banner, and the page's text to match.
  4. Open Settings > Recovery, tap Wipe this device and adopt server, confirm the banner clears and sync resumes.
- **`loadNeedsReconcile` in `MainApplication` swallow-behaviour.** It logs and returns on a `DbManager.executeNative` failure, so a broken DB leaves the flag at `false` and the client would sync against a fresh lineage. On a healthy install this cannot fire (`awaitReady()` succeeded just above). If a future change breaks that ordering, this becomes the first place to look.

## 2026-12-01 e2e command bus: open items

Everything described here is uncommitted in the working tree.

### `helol` — fast typing can scramble the mirror (FIXED 2026-12-01)

Reproducer: open a page on the emulator, focus its body block, then
`adb shell input text "hello"`. Measured 2026-12-01: 3 of 5 runs stored
`helol`, one stored `hlloe`, two stored `hello`. The in-app action runner
(`run_steps`, no IME) reproduces a worse variant: one block ends up holding
`hellohellohello` and the blocks after it hold fragments.

Cause, found 2026-12-01 from the `E2EChanges` log. The full write-up,
including the trace and the web equivalent, is `docs/typing_corruption.md`
at the repo root. In short: two copies of every block's text exist (the
CodeMirror document and `BlockRow`'s shadow plus `lastKnownText`), the
shadow lags during a burst, and `LaunchedEffect(row.textFieldValue.text)`
pushes the lagging shadow into CodeMirror with `Cm.setText` while also
rewinding `lastKnownText`. The next change event is then diffed against a
document that no longer exists and dropped as stale, and CodeMirror's
document is overwritten with older text.

A partial fix was tried and removed: `BlockRow.syncedWithCm`, a guard that
skips the push when the shadow came from CodeMirror, and a resync on every
dropped change. It cut the drops but the corruption remained
(`test_008` still failed, last with `stale_drops=2`). Not in the tree.

Ruled out: the CodeMirror side (every event arrived in order and
`applyChanges` produced the right strings on the JS thread), and
`text_diff` (the corrupt strings were already corrupt in the Kotlin shadow
before any diff was computed).

The fix is web's shape: one owner for the text. Android now mirrors
`complex_state/page_input_queue` and `page_input_executor` one file per
file. The push is gone (`EditableBlock` has no
`LaunchedEffect(row.textFieldValue.text)`), the `changes` event writes the
row, and the reconcile item is the only thing that writes into the editor,
under the two-part rule in `queued_input.rs`. `syncedWithCm` and
`lastKnownText` are replaced by one mark per block,
`lastTextReportedByEditor`. The two Android-only pieces are described in
the "Editor text has one owner" entry in `INVENTED_ON_ANDROID.md`.

`test_008` (the deterministic reproducer, 6 gaps x 10 iterations) passes.
`test_007` (real IME) now logs clean typing — `h`, `he`, `hel`, `hello` in
the `E2EChanges` log, with the "rust text != editor text, using editor
text" canary firing and the editor winning — and no longer fails on text.
It fails at page creation in the harness; see the entries below.

Still temporary: the `E2EChanges` `Log.i` lines in `EditableBlock.kt`, the
return value from `setText` in `cm.kt` and `editor.js`, and the `onEnter`
line in `PageSession.onEnter`. `test_008` reads the `E2EChanges` tail into
its failure output, so those lines earn their keep now.

### `focus_block` replies before the WebView has focus — FIXED 2026-12-01

Was: `E2eReceiver`'s `focus_block` posted `requestFocus` to the WebView and
answered straight away, so `test_007` slept `FOCUS_SETTLE_SECS = 0.5` before
`adb shell input text`. Now `E2eActionRunner.focusBlock` sets the selection,
focuses CM6, requests Android focus, and answers only once both
`webView.hasFocus()` and `cmBridge.hasFocus(id)` are true (polling every
10 ms, 2 s budget, `ok:false code:"not_ready"` on timeout). The sleep is gone
from `test_007`, which is now a fifteen-round loop.

## 2026-12-01 action system: open items

The action system itself is described in `E2E_ACTION_SYSTEM.md`. What is
unfinished about it:

- The full suite has been run (2026-12-01): 11 passed, 1 failed, 352 s.
- `test_006_command_bus.py` passes with contract 2, and `test_008` passes.
- `test_007` (fifteen rounds, real IME) gets through round 0 and fails in
  round 1 at `ui.create_page`, before it reaches the editor: "the New Page
  dialog never showed a text field", with the screen holding the nav row's
  context menu (`Rename AI typing 0`, `Hide AI typing 0`). The tap aimed at
  `+ New Page` landed on the row. That is the harness: opening a page costs
  about two `uiautomator dump` calls, creating one about five, at 1.1-1.9 s
  each because the accessibility service waits for the UI to go idle before
  it serialises. That cost is most of the 352 s, not the typing.
- (Deleted 2026-12-18) `E2eActionRunner.settleBudgetMs()` and `E2eEditorRegistry.resetCounters()`, both unused.
- The `noop` branch in `EditableBlock.handleChanges` now calls
  `noteStaleDrop()`. A duplicate change event from CodeMirror is legitimate
  and will trip it, which makes `stale_drops == 0` a bad assertion. Decide
  whether "a change that changed nothing" is a drop at all.
- Only the typing matrix exists of the test plan. Backspace squash, Enter
  mid-text, Delete, Move, the combined run, the debounce-boundary run and a
  menu-path test are unwritten, and the matrix does not cover Enter into an
  empty block (`keys.kt` routes that through `EnterWithoutSplit`).

## 2026-12-01 e2e harness vs the no-screen rule

Rule, from Zakke: no test reads the screen. Not `uiautomator`, not a
screenshot, not the accessibility tree — not in test logic and not in
failure output. A test that would need to see the screen asks him instead.

Where the tree stands against it:

- Seven tests drive the app through `support/android/ui.py` (`test_002`
  through `test_008`). Only `test_008`'s typing runs on the command bus.
- `failure_summary.py`'s `### SCREEN` line and `screen_line()` read the
  device, so the failure output breaks the rule as well.
- Nothing calls `artifacts.capture()`. No screenshot is written.

Cost of that path, measured 2026-12-01: one `uiautomator dump` takes
1.1-1.9 s, because the accessibility service waits for the UI to go idle
before it serialises and a blinking caret never does. Creating a page
costs about five dumps, opening one about two, leaving one about two. That
is most of the suite's 352 s, and it is why a tap aimed at `+ New Page`
landed on the nav row's context menu instead.

### The failure report

`support/android/failure_summary.py`. One report per failed test, printed
by `pytest_terminal_summary` after the traceback rather than inside it: a
typing test logs hundreds of lines, and a reason buried among them is not
a reason. Every line carries a fixed prefix — `### FAIL`, `### WEB`,
`### SCREEN`, `### APP`, `### POPUP`, `### CRASH` — so `grep '^### FAIL'`
gives the reason and `grep '^### '` the whole report.

It is built in `pytest_runtest_makereport`, not from a fixture. That is
where the exception exists: pytest does not throw a test's failure into a
generator fixture, so an `except` around a fixture's `yield` never runs.
That is why `artifacts/` was always empty.

## 2026-12-12 device V5 -> V6 migration, popup tap, tap-scroll

The migration that swaps `pages.page_status` (BLOB, a YrsActivePages doc) for
`pages.page_is_disabled` (TEXT) goes through
`fundamentally_edit_existing_col`, which rebuilds the table by
drop-and-rename. That fails on a device with `FOREIGN KEY constraint
failed, sql: DROP TABLE "pages"`: `every_block_in_existence` holds the only
reference to `pages`, foreign keys are enforced on Android, and the DROP's
implicit DELETE violates it. Web gets away with the same code because its
sqlite build has foreign keys off. Anything else that rebuilds a parent
table through that helper will hit the same error.

One device was repaired by rewriting its database by hand on 2026-12-12
(pull, decode each `page_status` blob with the `yrs` crate, rebuild `pages`,
bump `key_value_storage.schema_version` to 6, push back). A database still
on V5 will hit the error again.

FIXED 2026-12-18 in z_db: `execute_delete_old_table_and_create_from_scratch` (`db/src/migration.rs`) now runs `PRAGMA defer_foreign_keys = ON` first, and instead of renaming the temp table into place it creates the real table and inserts the rows back from the temp table, so the deferred violation counter settles before COMMIT. This supersedes the "not taken" list below, which named the defer option. The app's V5 -> V6 step is untouched. Tests: `z_db/db_wrapper/tests/rebuild_with_foreign_keys.rs` (parent and child with real rows) and `MigrationTest.testWalkFromV5WithRealRows` (V5 DB with pages and blocks walked to LATEST). A device that was already on V5 migrates normally after the update. Not run on a device beyond the dev check.
Options considered and not taken: `PRAGMA defer_foreign_keys = ON` inside
the rebuild (switches enforcement off for the whole transaction), the
rebuild toggling `foreign_keys` off and running `PRAGMA foreign_key_check`
before the commit, and the V5 -> V6 step doing the rename itself
(`ALTER TABLE pages RENAME COLUMN page_status TO page_is_disabled`) with no
table rebuild at all.

Two UI fixes that are in the tree (2026-12-12):

- A tap on an error popup expands it instead of dismissing it. Same
  mechanism as the rest of the toast stack, no API change.
- The scroll that split/merge/delete/arrow-nav need moved out of
  `EditableBlock.onFocused` into caret placement. Every tap focuses a
  block, so with the keyboard up each tap scrolled the page. `PageScroll`
  and `EditableBlock`'s `pageScroll` parameter were deleted 2026-12-18.

## 2026-12-19 ResetWorld and TheWorldWasReset

Added to the server for the web dev panel and web tester:

- `Request::ResetWorld` (no payload, drift-check exempt like `WipeDataset`). The handler wipes every table, mints a new drift version with reason "the world was reset" and `drift_solution = WipeSelfAndAdoptServer`, inserts the three seed pages server-side (hard-copied titles and bodies from the web `insert_three_pages`: "Grocery list", "Work notes", "Ideas"), then tells every connected socket, the caller included, to close with a push. Reply is `LoginReply`.
- `Response::TheWorldWasReset { drift_version, drift_reason }`: a new spontaneous push the socket sends just before closing. On web the spontaneous owner catches it, runs `db::dev_actions::wipe_local_and_pull_from_server()` and reloads; the reloaded client re-registers (the reset deleted `registered_users`) and bootstrap pulls the three seeded pages.
- Web only: dev sidebar button "reset world", window event `reset_world` (`expose_methods_for_testing/method_reset_world.rs`), and `reset_world(page)` in `web_e2e/tester/support/test_events.py`.

Android handles it since da9f573: `SyncListener.onWorldWasReset` forwards the push, `ReceiveLoop.handleWorldWasReset` wipes local data (`Recovery.wipeLocalAfterWorldReset`) and pulls from the server, `MainActivity` pops back to `nav_page`, and `worldResetTick` increments (exposed to e2e as `client_state.world_reset_count`). There is still no `resetWorld` method on `ServerLink` (nor a `ClientCommand::ResetWorld` use from Android); an Android client that was not connected during the reset learns about it at next login through the drift version mismatch. In the cross-client harness `reset_world` fresh-starts Android between modules, so the push reaches Android only in tests that keep the app running.
