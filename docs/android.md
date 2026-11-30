# Android

Written 2026-11-29. The last real check against the code was
2026-11-30. The full detail lives in android_app/docs/ - AI_READ_THIS.md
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

## Where it stands

It is stale relative to web. The docs describe intent that is still
worth reading (block editing, mobile-first, buffered edits, a lab for UX
experiments), but they are not a picture of current state.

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
why there is no drag handle and no manual dragging. ViewPage is a
Column with verticalScroll, not a LazyColumn, so every block is
composed.

rapier2d_wrapper is a Rust project living at android_app/rapier2d_wrapper/
since 2026-11-29, moved there from android_labs. The built .so and the
generated cascade/rapier2d_wrapper.kt are still copied by hand into
app/src/main/jniLibs and app/src/main/java/cascade/. update.sh does not
manage them. If the wrapper is rebuilt, copy them again.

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

The editor is CM6 in a per-block WebView, mirroring web's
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

Only arm64-v8a ships, minSdk 31.

build_and_install.sh runs :app:assembleDebug, insists on exactly one
physical device unless ANDROID_SERIAL names an emulator, installs with
adb install -r, and fails if the debug test receiver did not register.

Two e2e harnesses live in ../e2e_android_tests/. manual_tests/ is the
old Appium suite, still runnable via ../run-ui-tests.sh. tester/ is the
new cross-client suite: a Rust orchestrator starts the real server and
serves the web app, the web client runs in Playwright, Android is driven
by adb only (no Appium), and the two clients share one server. Run it
with cd ../e2e_android_tests && ./local_cargo.sh run. Do not edit
anything under e2e_android_tests/ unless the task is about the harness
itself; a test that is wrong gets reported, not fixed.

The Dev Tools page (debug builds only) runs a list of checks and logs a
pass/fail summary the harness reads. It is reached from the cog, then
Settings, then Developer, then Dev Tools.
