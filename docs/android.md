# Android

Written 2026-11-29. The last real check against the code was
2026-12-01. The full detail lives in android_app/docs/ - AI_READ_THIS.md
is the long one, MISSING_AND_STALE.md is the honest one. This file only
says what Android is, where it stands, and where to look.

## What it is

android_app is the Android build of the real app. Kotlin + Compose over
the same Rust crates via UniFFI. It is the second target every shared
crate has to keep building for. No Rust crate may break it.

The crates it consumes: z_db's db_wrapper and protocol,
client_table_blueprints, yrs, love_letter, text_diff, plus the builder
and executor crates from cqrs. Kotlin bindings land as
com.z_db.android_mascot, uniffi.protocol and rustlib.*.

android_app/vec_embed_android is the Android-only crate for on-device text
embeddings (fastembed + ONNX Runtime): page vec_embed, periodic
re-embed of open pages, semantic search. See android_app/docs/vec_embed_android.md.

## Where it stands

It is behind web on the editor: the two clients own a block's text
differently, and Android's shape is the one that corrupts under fast typing
(see Editing, below). Elsewhere it is the second target every shared crate
must keep building for, and the cross-client e2e suite exercises connect,
login, receive and reset against the real server.

Sync exists: connect, login, receive queued letters, apply, ack were
verified 2026-11-15. Not verified end to end: the send path,
two-client visibility, drift/reconcile, and wipe. The recovery screen is
reachable only while Lonewolf or LonewolfAndOffline.

The cross-client e2e suite has since verified connect, login, receiving
pushed pages, receiving pages created after the client connected, and
surviving a server wipe with a reset and re-register. The send path is
still unverified.

The UI was ported from the lab project on 2026-11-20: always-dark theme,
toast popups, the NewPagePopup, the Settings cog, NavRow with an eye and
a drop animation, the indent animation, delete ghosts, and the invisible
cascade physics engine. Steps 0-2 were verified in e2e; the rest only
compile.

2026-11-30 additions on the nav: a pen button beside the eye opens a
prefilled Rename dialog (nothing on web; web still has an ellipsis
menu). Settings > Developer has "Import / Export" (debug only), and
"Recovery" is reachable from the nav banner via the import-set
NeedsReconcile flag, not only from Lonewolf.

What Android does not have versus web: drag-to-reorder. The cascade
engine places blocks automatically and ignores touch; web's
bbox_drag_reorder_container has no Android counterpart.

The AI Lab package (z.zndroid.lab) is not mounted. MainActivity uses
MainContainer, so nothing in there is reachable from the app.

## The cascade engine

Blocks are positioned by a Rust physics engine, rapier2d_wrapper,
reached through cascade/PageCascade and CascadeColumn. That is why
inserts, deletes and moves make the blocks below fall into place, and
why there is no drag handle and no manual dragging. Blocks are no longer
Compose children: the engine's positions are pushed into the page's WebView
(`PageCascade.attachPositionSink` -> `Cm.setBlockPositions`) and the heights the
page measures come back through `Cm.heightSink` -> `PageCascade.reportHeight`.

rapier2d_wrapper is a Rust project living at android_app/rapier2d_wrapper/
since 2026-11-29, moved there from android_labs. The built .so and the
generated cascade/rapier2d_wrapper.kt are still copied by hand into
app/src/main/jniLibs and app/src/main/java/cascade/. update.sh does not
manage them. If the wrapper is rebuilt, copy them again.

## One WebView for the page

Added 2026-12-06. A page used to be a Column of one
WebView per block, each booting its own CodeMirror (about 1.3 s cold and 0.3 s
warm for two blocks, against 0.07 s for everything else; now about 0.15 s cold
and 0.11 s warm). Now
`markdown_conversion/PageEditorHost.kt` owns one WebView for the process,
prewarmed from MainActivity, and `editor_host.html` holds every block as an
absolutely positioned div (`zkHost.createBlock`). `Cm.create` adds a block to it,
`Cm.destroy` removes one, and `CmHost` routes events by the id inside them.
`EditableBlock` draws nothing; it owns the editor's registration, the effects and
the block menu. The `::` handle, the indent animation and the delete ghost live in
the host page. The page scrolls inside the WebView (`PageScroll` calls
`Cm.scrollBlockIntoView`). One WebView holds Android focus for the whole page, so
focus moving to a new block no longer waits on a WebView booting.

## Schema

Table schemas are managed by z.zndroid.db.migrations.MigrationManager,
which runs a transactional walk-loop on init. The current version is
SchemaVersion.V5; V5 dropped the physical backlinks table, because
backlinks became a computed query rather than a CRDT table. Frozen
snapshot files exist for each version.

V6 landed 2026-12-01: tbl_pages now declares page_is_disabled (TEXT)
instead of page_status (BLOB), matching web schema version 3. The V6
migration reads each page's own blob with YrsActivePages and writes
"true" or "false" into the same column, then renames it in place. The
schema drift detector, :app:compileDebugKotlin and
:app:compileReleaseKotlin all pass. Detail in
android_app/docs/V6_page_is_disabled_fix.md.

A host-side schema drift detector at android_app/schema_drift_detector/
compares the Rust blueprints against the Kotlin descriptors. It runs as
a preBuild Gradle task and inside build_and_install.sh.

## Editing

Fast typing corrupts block text (2026-12-01). The cause is known: Android
kept a Kotlin copy of each block's text and pushed it into CodeMirror,
while web lets the `content` signal own it and only pushes when the editor
genuinely differs. Fixed 2026-12-01 by mirroring web's page input queue:
`complex_state/page_input_queue/` and `page_input_executor/`, one file per
file. See `docs/typing_corruption.md`. The `E2EChanges` log lines in
`EditableBlock.kt` and `PageSession.onEnter` are still in the tree because
`test_008` reads them into its failure output.

The editor is CM6, one instance per block inside ONE shared WebView (see "One WebView for the page" below), mirroring web's
markdown_conversion: edit.kt applies changes, keys.kt decides, cm.kt is
the only file that talks to JS, and main_for_on_link_click/ handles
[[command|rest]] clicks. PageSession owns the rows, the batcher and the
pending focus, and every editing rule is a method on it, so keyboard,
soft keyboard and headless ops checks all run the same code.

PageBatcher mirrors web's batcher: an ordered queue of Edit / Add /
Delete / Move, a 500 ms debounce, one transaction per flush, and on
failure a popup plus a rebuild of the page from the DB. The rebuild
replaces web's APP_LOCKED, because a phone user cannot be told to
refresh the page.

Diffs come from `text_diff.getDiff` directly. A local fallback,
`computeDiff`, existed until 2026-11-30 because the Rust function used
to emit Insert/Delete where Replace was correct; the Rust fix landed
2026-11-30 and the fallback is gone. A getDiff bug is fixed in
text_diff, not worked around on the client.

On 2026-11-30 two device bugs found on 2026-11-25 were fixed:
"couldn't remove N items from an array" during a merge (the merge
branch computed its diff after mutating the row text, so the diff was
NoDiff and the boss never learned the merged text), and the caret
flashing after a split (the WebView's requestFocus ran before
Cm.setSelection and placed its own caret for a frame). Both fixes are
compile-verified; the editor has not been walked end to end since.

Android's sync gate is `syncMayRun()` = `ConnState.Connected &&
!needsReconcile`, matching web's `sync_may_run()`. `NeedsReconcile`
lives in `sync/owner_of_interacting_with_server/NeedsReconcile.kt`,
persists in `key_value_storage.needs_reconcile`, and is loaded by
`MainApplication.onCreate` before `connectToSocket`. Import is the
only current writer; reconcile and wipe-self clear it after a fresh
server pull commited. When the flag is set the nav banner shows
"out of sync with the server" even if the socket is healthy, so the
recovery screen is reachable.

Import and export are local-only (2026-11-30). The web version asks
the server to produce and consume a zip; Android writes and reads one
JSON file on the device via the Storage Access Framework
(`importexport/`), no server contact. The two web-export bugs the
plan doc named are fixed here: disabled pages are skipped, and
`is_main_menu_page` is included. Import rebuilds each page from frozen
blocks (`freeze_doc` + `snapshot()` + `buildMergeNewPage`), which is a
new yrs lineage even when the text matches, so the import ends gated
in NeedsReconcile and the user must reconcile back. Import refuses to
run while any page is open. Debug-only route "import_export".

## Build and test

./update.sh copies the Rust build outputs into the tree: .so files into
app/src/main/jniLibs/arm64-v8a/ and generated UniFFI Kotlin into
app/src/main/java/. It deletes and recreates those Kotlin folders every
run, so never hand-edit them. Before it, the crates have to be built:
../build_all_android.sh builds the five ZakkeN crates, and
z_db/build_web_and_android.sh builds z_db's protocol and db_wrapper.

Both arm64-v8a and x86_64 build, minSdk 31 (x86_64 is what the emulator
uses). Never hand-edit the generated Kotlin under `rustlib/`, `com/z_db`
or `uniffi`; `update.sh` recreates those folders every run.

build_and_install.sh runs :app:assembleDebug, insists on exactly one
physical device unless ANDROID_SERIAL names an emulator, installs with
adb install -r, and fails if the debug test receiver did not register.

Two e2e harnesses live in ../android_e2e/. manual_tests/ is the
old Appium suite, still runnable via ../run-ui-tests.sh. tester/ is the
new cross-client suite: a Rust orchestrator starts the real server and
serves the web app, the web client runs in Playwright, Android is driven
by adb only (no Appium), and the two clients share one server. Run it
with cd ../android_e2e && ./local_cargo.sh run. Do not edit
anything under android_e2e/ unless the task is about the harness
itself; a test that is wrong gets reported, not fixed.

The tester drives the editor through a debug command bus rather than raw
adb input, because a broadcast costs 100-200 ms and two edits have to be
able to land inside one 500 ms batcher window. `run_steps` carries a whole
list of editor actions in one broadcast and the app paces them. See
android_app/docs/E2E_ACTION_SYSTEM.md.

The Dev Tools page (debug builds only) runs a list of checks and logs a
pass/fail summary the harness reads. It is reached from the cog, then
Settings, then Developer, then Dev Tools.
