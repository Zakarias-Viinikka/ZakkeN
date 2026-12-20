Sunday, 20 December 2026 (edit-page popup: remove from menu, delete page, title input)
======================================================================================

The main menu's edit-page popup now works. "Delete page" calls
`ui_ops::disable_page`. "Remove from menu" calls new
`ui_ops::change_main_menu_status(page_id, false, session_id)`. The title field
is a `TitleInput` component: on every input it calls new
`ui_ops::edit_title(page_id, new_title)`, which finds the title row and runs
`writes::edit_title_for_page` against the page's yrs doc.

The menu flag is in two tables: `pages.is_main_menu_page` (what
`reads_wrapper::pages::is_main_menu_page` reads, used by the apply path and as
the ui_op's guard) and the title row's
`every_block_in_existence.is_part_of_main_menu_page` (what `get_all_menu_pages`
and `get_all_disabled_pages` filter on). Both are written; the other block rows
are left alone because nothing reads their copy.

Love letter: `ChangeMainMenuStatus { page_id, is_main_menu_page }` appended at
the END of `LoveLetterSketch` and `LoveLetter` (frozen bincode order). No
snapshot. Sending builder `change_main_menu_status.rs`, receiving builder in
`receiving_love_letter_ops/`, executor
`change_main_menu_status_from_received_letter.rs` (both columns in one
transaction), `uniffi_exports.rs`, apply_letter arm, server
`apply_letter.rs` + `operations_pages::update_page_is_main_menu_page` +
love_letter_parser. drift_guard's `turn_one_change_into_a_love_letter.rs`
rejects it in the page-level arm. Android not touched: its exhaustive `when`s
over `LoveLetter`/`LoveLetterSketch` need regenerated bindings.

Buttons are `RemoveFromMenuButton` and `DeletePageButton` in
`action_buttons/`, each taking the `EditMenu` signal; `edit_title_menu.rs`
renders them.

Sunday, 20 December 2026 (an Enter that arrived while composing no longer vanishes)
====================================================================================

`android_e2e/tester/tests/test_010_enter_then_letter.py` failed about half the
time with one Enter missing. A traced failing run: 12 physical Enters, 15
keydowns (11 claimed, 4 skipped as composing). Three of the skipped ones got a
follow-up `code=Enter` keydown that was claimed, so their Enter survived; the
fourth was skipped by the composing check, its `insertLineBreak` was prevented
by `onWindowBeforeinput`, and no follow-up keydown came. Handled by (a) in the
table: the loss was in capture.

Fix: an Android-only switch in `input_capture.js`,
`cmBridge.setClaimReportedKeysEvenWhileComposing(true)`, off by default so web
is unchanged, turned on from `cm.kt`'s `onPageFinished` just before
`setInputCaptureEnabled(true)`. With it on, a `REPORTED_KEYS` keydown is
claimed before the composing check (logical key from `e.key`, else `e.code`);
the editor id falls back to the last editor seen still in the document when
the target is not another editable; `insertLineBreak`/`insertParagraph`/newline
`insertText` are always prevented and either dropped as the duplicate of a
just-claimed Enter (one credit flag cleared by the next keydown, keyup, other
beforeinput or pointerdown, event order not timers) or converted into an Enter
`key_press` when no keydown was claimed. Detail in
`android_app/docs/PAGE_INPUT_QUEUE_HANDOVER.md` and `INVENTED_ON_ANDROID.md`.
`postInput` now logs an err_msg for the two returns that used to be silent.

Result: test_010 10/10 on the final build; full Android suite 15 passed.

Tuesday, 14 December 2026 (groups feature, web client)
======================================================

Groups are in on web: a group is two rows in the flat frac-ordered list,
a `group_start` and a `group_end` sharing a `group_id`, with the children
between them. No nesting. The row role lives in the row's meta JSON:
start is `{"group_role":"start","group_id":"<id>","hide_group":false}`,
end is `{"group_role":"end","group_id":"<id>"}`. Everything else is a
plain text row. The planning docs that got it there are archived at
`zakken_spikes/old_stuff/groups_feature_2026-12-14_*.md`.

Storage (schema version 4): `every_block_in_existence` gained a NOT NULL
TEXT `meta` column (added by `web_migrations/schemas/version4.rs` via
`add_column`, default `''`). Meta travels builder -> executor -> mirror
-> `BlockRow.meta`. `FinalBlock`, `ExistingBlock`, `ReconcileOp::Insert`
gained `meta`, and `ReconcileOp::UpdateMeta` is new.

Love letters: three new variants appended at the END of both enums —
`CreateGroup`, `RemoveGroup`, `MoveGroup`. A group is created and removed
in one letter carrying both ids, so an unbalanced group cannot happen.
`MoveGroup` carries the whole group's block ids in page order. Server
applies them as plain snapshot merges.

Builder/executor: new `create_group`, `remove_group`, `move_group`,
`edit_block_meta` and matching executor ops. `EveryBlockInExistenceInsertCtx`
gained `meta`. `new_every_block_in_existence_row` takes a trailing
`meta: String`.

Web: `group_structure.rs` is the pure module (parser, spans, caret
eligibility, range-touch check, emptied check, unit tests).
`callbacks/on_navigate.rs` skips group ends and collapsed children;
`on_merge_with_above.rs` and `on_delete_request.rs` merge across edges
into the nearest text row (group_start included), backspace on a
group_start does nothing, delete refuses on marker rows. `on_move_group.rs`
drives a whole-group drag (same page: `ui_ops::move_group` = one letter;
cross page: `ui_ops::move_group_to_another_page`). Emptied groups are
removed after delete/merge/drag-out on the acting device only.
`main_for_group_actions.rs`: group from marker selection (refuses when
the range touches an existing group, ignores the title), delete group
from the special menu keyword ("delete group"), toggle hide via meta edit.
The drag box (`sync.rs`) gained hidden/in-group/group-row flags, indents
children, hides collapsed children, and makes group ends non-draggable;
a group drags by its header.

Shell environment note: the tests fail against stale wasm if
`RUSTFLAGS=-C link-arg=-fuse-ld=mold` is exported — wasm link rejects it
and trunk's rebuild dies. Run with `RUSTFLAGS= HEADLESS=1 ./local_cargo.sh run`.

Android: bindings for love_letter, client_table_blueprints and
data_builder need regenerating; ApplyLetter.kt's `when` needs the new
variants; Android schema needs version 4. Handed off.

Sunday, 13 December 2026 (letters and newlines take the page input queue)
======================================================================

Enter followed immediately by a letter corrupted blocks on Android. Two causes.

**A key was decided from several documents.** `applyOneKeyPress` read the snapshot, then the text, then the completion state in separate bridge calls. On Android each is a round trip, so a letter could land between them and the decision applied one document's cursor to another document's text — the split then happened at 0 in a block that had text. New `cmBridge.getFullSnapshot` returns anchor, head, doc length, range count, completion state and the text from one `EditorState`, and `decide` runs against that alone. New `cmBridge.placeCaret` computes the offset inside the page in the same turn that dispatches the selection, so "end" cannot be computed from text that has since moved, and it answers with the resulting selection — the separate `selection()` / `hasFocus()` read-backs are gone from the critical path (the focus one stays behind `TRACE_PAGE_INPUT`).

**Letters were never in the queue.** `typedTextFor` returns null when a keydown has no `code`, which is every soft-keyboard letter, and `adb input text` produces no keydown at all. Those letters were inserted natively the moment they arrived, while a split's caret placement was still in flight, and the placement then put the caret back in front of them. `input_capture.js` gained a capturing `beforeinput` listener: a non-composing `insertText` becomes the existing `typed_text` item, with `preventDefault` and `stopPropagation` (CodeMirror handles `beforeinput` on its own contenteditable and would otherwise insert it a second time). Guarded on `e.isComposing` only — the module-level `composing` flag is sticky, a `compositionstart` with no matching end leaves it true for the rest of a burst, and gating on it would leave half the letters native.

`insertLineBreak` is prevented the same way. It is the browser's default newline for an Enter keydown `onWindowKeydown` skipped because it read the keydown as composing; left native it landed in a block outside the queue, and a newline inside a block moves where the next Enter splits, so the letter after it went into a block that already held one. Enter's real split comes from the key path, so the default was a duplicate. Composition and `insertCompositionText` are never prevented.

**`currentTarget` outlives idle.** A letter captured just before a split's caret placement carries the old block as its physical editor and can reach the queue after the ack, i.e. after `QueueWentIdle`. Clearing the target there sent the letter back to the block that had just been split. It now survives idle and is replaced by the next pointerdown or caret destination; `resolveTargetBlockId` falls back to the physical editor when the target's handle is gone.

Split and merge catch-up now uses `waitForAppCopyToCatchUpTo`, which returns `AppIsLonger` as soon as the app's copy is longer than the snapshot text instead of waiting out `APP_COPY_CATCH_UP_TIMEOUT_MS` on a comparison that can never succeed, and the key is re-read and re-decided up to `KEY_DECISION_MAX_ATTEMPTS`.

Diagnosis notes worth keeping: a per-event `console.log` in the `beforeinput` listener slowed the loop enough to make the test pass — an instrumented run is not a result. The counters had to be dumped once per Enter instead. `TRACE_PAGE_INPUT` in `MainForApplyingQueuedPageInputInOrder.kt` prints one line per item with `target_before`, `target_after`, `physical` and `resolved`.

Test: `android_e2e/tester/tests/test_010_enter_then_letter.py`. Twelve `adb input text d` + `input keyevent 66` injected as one device-side burst, no adb round trip between them, and nothing in the test names a block for the letter.

Unrelated, same session: the web menu gained a `[+]` new-page button (`leptos_components/new_page_popup.rs`) — a title popup that calls `ui_ops::create_new_page` and navigates to `/MainContent/<page_id>` on success, with the dialog staying open and the title intact on failure.

Friday, 30 October 2026 (naming pass and batcher refactor)
======================================================

Naming pass across cqrs, plus a batcher rewrite to the owner+handle convention. New naming guide at `ZakkeN/docs/coding_style.md`.

**Renames in `web_interface/src/`**

- `server_link/` → `owner_of_interacting_with_server/`. The folder owns all server-interaction logic: socket, identity, send, receive, bootstrap, two-tab guard.
- `receive.rs` → `main_for_receiving_spontaneous_love_letters_from_server.rs`.
- `identity.rs` → `main_for_login_and_registration.rs`.
- `merge.rs` → `main_for_applying_love_letter_from_server_to_app.rs`.
- `send.rs` → `send_unsent_love_letters_to_server_if_there_are_any.rs`.
- `two_tab.rs` → `two_tab_guard.rs`.
- `db/kick_send.rs` → `db/main_send_unsent_love_letters.rs`. Function `kick_send()` → `main_send_unsent_love_letters()`. Internal behaviour unchanged (still a doorbell sending `()` on a global channel), but the name follows caller pov per the new guide.

Call sites updated: `lib.rs`, `main.rs`, all `mod.rs` files, and any use of the old names.

**Batcher rewritten to owner+handle**

Old shape had a shared `RwSignal<Vec<PendingWrite>>` on both the handle and the run loop, and the handle both mutated the list and sent a `Poke`. That doesn't fit the owner+handle convention: channels are the pipe, and state is only shared when the state itself is what the split is about.

New shape:

- `BatcherHandle::spawn_task_and_get_handle()` creates the channel, spawns `run_batcher_task` on `spawn_local`, returns the handle.
- The run loop owns its own `Vec<PendingWrite>`.
- Handle's `push_edit` / `push_add_block` send `BatcherMsg::Push(PendingWrite::*)`.
- `BatcherMsg::Poke` is gone. `Push` is the poke.
- `flush_now()` unchanged: sends `BatcherMsg::Flush { reply }` and awaits the oneshot.
- `batcher/mod.rs` no longer re-exports `Batcher`; only `BatcherHandle`, `PendingWrite`, `run_exclusive`.
- `main.rs` calls `BatcherHandle::spawn_task_and_get_handle()`, the `spawn_local(batcher.run())` block is gone.

**Naming guide**

`ZakkeN/docs/coding_style.md`. Vocab (handle, wrapper, core, main, shared, guard, executor), owner+handle pattern, `shared_owner/` for signals with many writers, caller/client pov vs internals, rxtx naming, and named examples.

Thursday, 29 October 2026 (structural refactor across cqrs, yrs, z_db, blueprints, love_letter)
=========================================================================================

Full plan lives in `cqrs_state_synchronization/refactor_plan.md`. Read that for the details. Below is what changed behaviourally and where things live now.

**Behaviour changes (small, intentional)**

- The receive task logs in on every connect, not once at task start. Login moved into the reconnect handler; the `first_connected` flag was deleted. Every connect runs login → kick_send → start_over_fresh (once, guarded) → pull_unsent.
- A remote page-disable shows a popup and does not navigate the viewer away. `REMOTE_DISABLED_OPEN_PAGE` was deleted. The user keeps working; the page just stops appearing in the menu.

**cqrs workspace — where things live now**

- `page_executor.rs` became `page_executor/`: `transaction.rs` (`run_in_transaction`), `operations.rs` (seven `*_requires_three_db_*` fns), `merge_plan.rs`, `table_writes/{pages,every_block,love_letter}.rs`. The four transaction macros are gone.
- `web_interface/src/db/` is layered: `write_lock`, `cached_ids`, `key_value_storage_db_actions`, `kick_send` at the bottom; `reads/` above; `writes.rs` above that; `batcher/` above that; `ui_actions/` above that; `server_link/` and `leptos_components/` at the top. `kick_send` moved into `db/` so `db` no longer imports upward.
- `complicated_signal_flow/` stays as the home of the plain signal types: `rows.rs` (`BlockRow`, `LocalPages`), `block_input_event.rs`, `ui_signals.rs` (`APP_LOCKED`, `FOCUS_BLOCK_ID`, `FOCUS_BLOCK_AT_START`), `focus.rs` (`at_end`, `at_start`). `OpenPages` moved to `page_state.rs`.
- `MainContent` split. Callbacks moved to `main_content/callbacks/`. Both load effects moved to `page_loading_logic::install_load_effects`. `OpenPages` has methods `boss_for_page`, `page_for_block`, `page_and_boss_for_block`. `new_local_block_id` is in `src/new_local_block_id.rs`.
- `server_link::receive`: `spawn_worker` → `spawn_task_for_receiving_socket_messages`, `run_worker` → `task_for_receiving_socket_messages`. Channel names describe what crosses them.

**Workspace-check gotcha**

`Cargo.toml` no longer has `default-members` (it hid web_interface from rust-analyzer). `local_cargo.sh` now auto-adds `--workspace --exclude web_interface` for `check`/`build`/`test`/`clippy` when run from the workspace root with no scope arg, so `c c` from the root only checks the three native crates. web_interface still checks on trunk save (or from inside `web_interface/`). `.zed/settings.json` in `web_interface/` sets the wasm32 target for rust-analyzer when Zed's root is `web_interface/`.

**Sibling crates**

- yrs (X1): `yrs_wrapper.rs` (~700 lines) became `yrs_wrapper/{mod,types,keys,errors,apply_update,block_lookup,frac_position,text_edit,snapshots,boss}.rs`. Macros `generic_error!`, `lock_poisoned!`, `read_doc!`, `write_doc!`, `guarded!` replace ~17 lock-poison map_errs, ~16 `prevent_deadlock(...)` wrappers, and the `GenericError{ErrorInfo{file: file!(), ...}}` construction. `apply_update_bytes` replaces the three decode-and-apply-update copies. `find_block` replaces three find-by-id loops. `yrs_active_pages.rs` and `yrs_backlinks.rs` got the same treatment. Public paths unchanged through `yrs_wrapper/mod.rs` re-exports.
- z_db (X2): `web_internal_db/db_helper.rs` — 36 fns collapsed from 4 lines each to one line each over four generic helpers. `protocol/payload.rs` split into `payload/{create,read,update,delete,types}.rs`, `pub use` at `payload/mod.rs` so `protocol::payload::*` still works.
- client_table_blueprints (X3): `row_values.rs` with `text_value`/`blob_value` replaces the ~16 `ColumnValue` struct literals. `new_table_*` in every `tbl_*.rs` reads column names from the `SchemaColumn` consts. `#![allow(non_snake_case)]` removed.
- love_letter (X4): `lib.rs` is now a table of contents. `broken_heart.rs`, `sketch.rs`, `letter.rs`, `build_a_love_letter.rs`, `bytes.rs` split out. Variant and field order frozen.

**Bugs found, not fixed**

Ten items in `refactor_plan.md`. The interesting ones: same-page `move_block` edits a freshly-loaded boss instead of the open one; `apply_blob` reads the mirror before `run_exclusive` flushes the batcher; yrs `AtEnd` uses array order not frac key order; `Batcher::flush` drains pending before begin.

**Cross-workspace**

cqrs, yrs, z_db/web_internal_db, client_table_blueprints, love_letter, zakken_server all `c c` green. No consumer outside the repo needed updating; builder/executor old paths still resolve through `mod.rs` re-exports.

Wednesday, 28 October 2026 (audit pass, reconnect fix, client_internals cleanup)
==============================================================================

Docs pass first, then audit, then three real fixes.

Docs: `plan.md` rewritten against the code (it still described
`ConnectedClients` and a request list without `Ack` /
`GetMyUnsentLetters`). `guide_to_interacting_with_server.md` gained
the register-then-login paragraph, the "client starts disconnected"
line, and a pointer to `shared/server_protocol/src/responses.rs`.
`plan_for_general_data_management_ops.md` moved from `artifacts/` to
the repo root; the two docs pointing at the old path were fixed.

Protocol split: `shared/server_protocol/src/request.rs` lost the
reply-only structs. `PageRow`, `GetAllYrsPagesPayload`, `UnsentLetter`
and `GetMyUnsentLettersPayload` now live in a new `responses.rs`.
`lib.rs` re-exports everything, so no call site changed.

Reconnect bug fixed. `run_worker` only logged in once at task start;
every socket reconnect produced a fresh server-side socket with no
user attached, so every request after a transport blip failed with
"not logged in" until a page reload. Two changes: `socket_web.rs`
fires an `on_disconnect` hook that clears the router's pending map
(so in-flight callers error out instead of hanging), and `core.rs`
watches the second and later `ConnStatus::Connected` to feed a
reconnect signal into `receive.rs`. The worker re-runs login,
`kick_send` and `pull_unsent` on each reconnect.

`accept_letter` now wraps its whole db section in one transaction.
Before, a failure while queueing unsent rows left the letter row
committed, so the client's retry created a second `letter_id` for
the same edit and a duplicate unsent row per user.
`begin_all_or_nothing` at the top, `regret_everything` on every error
path, `everything_went_perfectly` at the end.

`start_over_fresh` (renamed from `bootstrap`). Refuses to run if the
local db already has pages. `GetAllYrsPages` returns the server's
full set, and merging that into a non-empty local db is a union across
divergent lineages. Anything with local pages goes through
reconcile/adopt instead.

Cleanup: removed `client_internals/web` and
`client_internals/android`. Both were orphaned after the socket halves
moved into `shared_internals` as `socket_web.rs` /
`socket_android.rs`; nothing depended on them and both were
workspace-excluded. `local_cargo.sh` no longer cds into them.
`Router`'s host-target dead_code warnings got a `cfg_attr(not(any(
wasm32, android)), allow(dead_code))`.

`c c` green on both workspaces.

Wednesday, 28 October 2026 (web client talks to server)
========================================================

The web client now talks to `zakken_server`. `client_internals/`
got a real shape: `shared_internals` owns both the socket
connection and the response router. `Router::new(url, on_love_letters,
on_conn_status)` opens the socket, spawns the dispatch loop and the
retry loop, returns a `RouterHandle`. `Router` is a private struct
that never escapes. Per-target socket code lives in
`src/socket_web.rs` and `src/socket_android.rs`, both exposing
`spawn(url, outgoing_rx, incoming_tx, on_conn_status)` and
`spawn_dispatch(router)`, so `Router::new` is identical for both.

`web_interface/src/server_link/` has the whole lifecycle: `core.rs`
(start, ConnStatus -> border, two-tab Web Lock), `identity.rs`
(register/login, no auto-suffix — server "already taken" tells the
user to pick a different name in /setup and reload), `merge.rs`
(one letter -> boss merge + mirror reconcile), `receive.rs`
(bootstrap + receive worker), `send.rs` (client_love_letter queue ->
SendLoveLetter, retries with backoff, popup after 3 consecutive
errors on the same letter).

Persistence: `tbl_seen_server_letters` tracks received letter ids.
Written before the ack so a crash between apply and ack doesn't
re-apply. Cleared on `NoSuchUser` login reply — stopgap for
"server db wiped" until the dataset-generation id lands.

Concurrency: a global `WriteLock` serializes every write entry point
plus the batcher flush and the apply path. Replaces the earlier
"20ms poll for no open transaction" idea, which was look-then-act and
had a hole.

Bug fixed during testing: the wasm socket writer was spawned before
the `WebSocket` reached `OPEN`, so the first send threw and killed
the writer. Fixed by waiting for `OPEN` before draining the outgoing
queue.

Milestone observed end to end: web-client edit reaches the mock client
via `sync`; mock-client edit reaches the web client via the server's
push and is acked.

`oct_27_plan.md` moved to `zakken_spikes/artifacts/oct_27_plan.md` for
reference. The plan was implemented across two sessions with shape
changes (write lock added, router reshape done on 28th).

Tuesday, 27 October 2026 (Enter-split, local block ids, arrow keys)
====================================================================

Enter in a non-empty, non-title block now splits at the cursor, through
a new `on_split` callback carrying (block_id, text_before_cursor,
text_after_cursor). Enter in an empty block or the title behaves as
before. The three-newlines rule and `check_if_should_make_new_block`
are gone. The textarea blurs on Enter so no caret is left behind during
the split. Shift+Enter also splits now — no distinct shift path.

Blocks appear before the DB has them. The batcher's queue is now an
enum of Edit and AddBlock entries, run in order. `flush` writes the
pending edits first, then the add, all in one transaction. A new
`write_edit_run` helper does the edit writing. `push_add_block` queues
an add and returns immediately. `ui_actions::add_block_unflushed` is a
version of `add_block` that skips `flush_now()`; the batcher's own
flush needs this or it deadlocks.

`on_split` makes the new block id in the UI (`new_local_block_id`, 32
random hex characters). It queues the old block's trim and the new
block's add, updates `page.blocks` in one go with the new row directly
after the old, then sets focus at the start of the new block.
`split_block_at_cursor`, the DB reload after a split, and the
`db_helpers_for_web_client` import in main_content.rs are removed.

Arrow keys: Down at the very end of a block focuses the start of the
block below. Up at the very start focuses the end of the block above.
Otherwise the browser handles the arrow key. Holding Shift, Ctrl, Alt
or Cmd skips this so selection still works. Goes through a new
`on_navigate` callback and the existing `FOCUS_BLOCK_ID` /
`FOCUS_BLOCK_AT_START` signals.

Untested against yrs: whether a 32-hex id is accepted as a block id.
The queued add also relies on the executor skipping its own begin and
commit when a transaction is already open. Neither was checked against
a cargo check report this session.

Saturday, 24 October 2026 (focus bug closed)
=============================================

Focus-on-split closed.

Cause: `.ps-box.ps-unmeasured { visibility: hidden }`. Blocks created
by `fast_add` in `sync.rs` come in with `measured: false` and get that
class. A `visibility: hidden` textarea still accepts `.focus()` — the
browser sets `document.activeElement` to it — but does not route
keyboard input to it, so keystrokes stay on the previously focused
textarea. The `FOCUS_BLOCK_AT_START` effect cleared the signal on the
first attempt regardless of visibility, so its retry loop never ran
after the block became visible a frame later.

Reproduced in `tmp_focus_test`: added the same CSS rule keyed off
`measured`, plus 2-second delays on both the mount-effect measurement
and the ResizeObserver `observe()` call. Under that delay the new
block stayed hidden long enough for the focus effect to fire. Console
showed `active=<new id>` and `visibility=hidden`, and typing went to
the old block. That's the production symptom.

Fix: replace the rule with `opacity: 0; pointer-events: none`. Same
invisible-until-measured visual, but the textarea stays focusable and
gets keyboard input.

`tmp_focus_test` can be deleted, or kept with the 2-second delays
reverted as a "focus lands on new block" regression test.

Wednesday, 21 October 2026
==========================

Delete flicker and delete focus are closed. Merge into block above,
split by three newlines, and focus-on-split are open.

Delete flicker: sync_from_props in sync.rs gained a pure-delete fast
path (fast_delete) and a pure-add fast path (fast_add). Both detect
the trivial change (exactly one block gained or lost, order otherwise
unchanged), skip the full rebuild, mutate the existing boxes, and let
commit + release_pass animate the remaining blocks. Anything else
still falls back to the full rebuild.

Cursor after delete: on_delete_request reads the block above before
deleting and sets FOCUS_BLOCK_ID to it. MyBlockContent focuses it and
parks the cursor at the end.

Merge into block above: Backspace at position 0 of a non-empty
non-title block fires on_merge_with_above. Handler reads the above
block's current content from page.blocks (kept in sync by
on_block_input via a content-field update). If above is empty, delete
above; otherwise append the current block's text to above, then delete
the current block. Cursor lands at the join point.

Split rule: three newlines in a row (was two). An 8-row minimum was
added then removed. The split path reloads page.blocks from DB after
add_block rather than inserting locally, because local inserts could
drift from yrs frac order and produce "no room between" errors on
the next split.

FOCUS_BLOCK_AT_START added alongside FOCUS_BLOCK_ID, so split can
park the cursor at the start of the new block rather than the end.
Both are ArcRwSignal<Option<String>> statics in
complicated_signal_flow/core.rs.

complicated_signal_flow.rs became a folder: complicated_signal_flow/,
with core.rs holding the old contents and mod.rs re-exporting.
External use paths unchanged.

Black box identity bug fixed: id_map is now written back in
sync_from_props, and fast_add / fast_delete keep it synchronised.
Before the fix, every rebuild reminted internal_ids, destroyed every
textarea, and threw away measurements and cascade state.

Focus-on-split: still broken at the end of this session. Fixed the
next session; see the "focus bug closed" entry above.

Tuesday, 20 October 2026 (end of session)
==========================================

Batcher, text-input event, block creation, block deletion.

Batcher lives in complicated_signal_flow.rs. BatcherHandle is cloneable
and has push_edit(boss, block_id, diff) and flush_now(). Batcher::run
drains the channel; a poke starts a 500ms gloo-timers debounce that
drains on either timeout or an explicit Flush message. Pending edits
are grouped by block, squashed with combine_getdiff_results, and applied
through ui_actions::edit_block inside one transaction. On failure: whole
batch rolls back, APP_LOCKED flips true, popup tells the user to copy
and refresh. MainContent reads APP_LOCKED and changes the background.

Every ui_actions write entry point now takes a BatcherHandle and flushes
first: add_block, create_new_page, disable_page, move_block,
move_block_to_another_page. edit_block is flush-free (it's the target).
load_offline flushes before replacing the boss.

Text input goes through BlockInputEvent (block_id, old_text, new_text,
was_enter, cursor_pos), from MyBlockContent up to on_block_input. The
Enter-split rule: Enter was pressed, block was non-empty, new text ends
with two newlines, cursor was at the end. On that path the \n\n is
pushed to the batcher first, then add_block runs, then the new block is
appended to page.blocks locally (no reload). Focus via FOCUS_BLOCK_ID.

Backspace or Delete in an empty non-title block asks MainContent to
delete, refused if there's only one normal block left.

Page and PageLoadState moved to page_state.rs. OpenPages (page1 plus
RwSignal<Option<Page>> page2) is created in main.rs, put in context, and
MainContentRoute resets page1's fields when the URL page_id changes
using leptos batch().

text_diff::get_diff had an underflow when the shared suffix overlapped
the shared prefix (old "a\n\n" -> new "a\n\n\n"). Capped the last
deviation position before subtracting.

MyBlockContent: no body placeholder, subtler border, auto-size retried
across a few frames on mount.

Tuesday, 20 October 2026 (later)
================================

Cross-page move, plus real session id / user id / time.

Session id comes from key_value_storage and increments on each reload.
User id comes from key_value_storage; /setup and UserGate in main.rs
force first-run username setup. get_time() in lib.rs replaces FAKE_TIME.
The three FAKE_* constants are gone. cached_ids.rs holds the two pub
statics; init::init_all fills them;
db/key_value_storage_db_actions.rs does the read/write.

Cross-page move: add_block gained
insert_with_existing_block_id: Option<String>. When Some, it calls
insert_new_block_with_preexisting_id and builds a CreateNewBlockWithId
letter. move_block_to_another_page runs delete_block on the old boss and
add_block(Some, ...) on the new boss, both executors in one transaction.
on_move in MainContent resolves both bosses via get_boss_from_page_id.

PositionToInsert is now AtEnd or Between { block_id_of_above,
block_id_of_below }. SpecificPosition is gone.

Two letters, not one: RemoveBlock deletes the every_block row on the
old page; CreateNewBlockWithId recreates it under the same block id.
At-least-once delivery means re-sent letters converge.

Errors at init, load, edit, and move surface as popups via
small_components::popup::create_popup instead of being swallowed.

Tuesday, 20 October 2026
=======================

Move within a page works end to end.

The position field on every_block_in_existence was a Real holding the
row's id. Replaced with frac_position: Text, a hex string from a new
smart_frac_index crate at the root of ZakkeN (built around the
fracindex crate). Two blocks compare by this string; ties break by
block id. The string never runs out of room between two neighbours, so
nothing ever has to renumber.

yrs: every block now has a frac_position field. get_entire_page sorts
by (frac_position, block_id) and refuses a block without one.
move_block writes a new position, it does not delete and re-insert.
insert_new_block_with_preexisting_id added for the eventual cross-page
path. get_frac_position_of_block exposes the current value.

love_letter: MoveBlock { block_id, target_page_id, new_frac_position }
on both enums. The letter carries the exact value, not "between A and
B", so every device writes the same position.

builder/executor: move_block and move_block_requires_three_db_actions
(update pages blob, update this block's frac_position, insert letter).
add_block_requires_four_db_actions renamed to
add_block_requires_three_db_actions because set_block_position_to_id is
gone.

web_interface: ui_actions::move_block wraps the builder and executor.
on_move in MainContent calls it for same-page drops; cross-page drops
log and do nothing. get_all_blocks_for_page uses get_data_ordered with
the frac position as the order key.

Open: moving a block does not re-order the page until reload. Also
open: cross-page move needs a letter shape that can hold two edits, one
per page, which is not decided.

finished fixing issues and old logic since repurposing began, good to move forward from here and build out project

LocalPages rewritten. Don't need to say more, look at the struct for details. Comments explain the fields.

get_all_menu_pages replaced get_title_and_id_of_all_menu_pages.

New db related files and docs that explain them.

Dev sidebar functional.

Disable page button functional, want to change how it works, but for now it's fine.

Docs should be up to date.

Tuesday, 6 October 2026
=======================

changes since last write:
- cqrs builder: delete_page renamed to disable_page. EverythingForDeletePage renamed to EverythingForDisablePage.
- cqrs executor: delete_page_requires_three_db_actions being replaced by disabled_page_requires_three_db_actions. New shape: update pages.PAGE_STATUS with the new active_pages blob, set page_is_disabled on every every_block row for that page, insert the uncommitted diff. No delete_row_where calls. The old version still had two.

new context learned this session:

the column for this already exists. It's page_is_disabled, a Text column, in new_table_every_block_in_existence and in new_every_block_in_existence_row (defaults to "false"). Added in the most recent commit. No migration needed. Value when disabling is Col::Text("true".to_string()).

EverythingForDisablePage has no every_block ctx on purpose. Nothing about this operation is per-block - the executor derives which rows to touch from page_id alone. EveryBlockInExistenceUpdateCtx only exists for edit_block because that operation names one specific block.

PagesUpdateCtx.new_blobbed_page now means two different things. For edit_block it's the page's own yrs snapshot. For disable_page it's the active_pages blob going into PAGE_STATUS. Same field, two meanings. Needs resolving - rename to something neutral, or split the struct.

the page counter is going away. page_ctr, LocalPages, and the db rows are three copies of the same list, and they disagree whenever one of them is wrong. Instead: read the page list from db on load, selection becomes Option<usize> so None can mean "nothing selected", and the move buttons are bounds checks instead of arithmetic on a counter. Titles come from every_block_in_existence (is_title + is_part_of_main_menu_page), which get_title_and_id_of_all_menu_pages already queries.

every read path has to decide what to do with disabled pages. get_title_and_id_of_all_menu_pages, get_data, get_entire_page. Filter in the query, or filter at the caller. Not decided yet.

Tuesday, 6 October 2026
======================

changes since last write:

- z_db: `SelectArguments` got a `Three` variant. sql_builder's `to_sql_condition` and `would_delete_everything` have matching arms.
- z_db web_output rebuilt with wasm-pack, copied to cqrs via `update_hard_copied_z_db_web_output.sh`, connection name renamed `leptos_db` -> `cqrs`.
- builder: `delete_page` renamed to `disable_page`. `EverythingForDeletePage` renamed to `EverythingForDisablePage`. Signature dropped `boss_of_yrs` (was unused).
- executor: `disabled_page_requires_three_db_actions` replaces `delete_page_requires_three_db_actions`. No more `delete_row_where`. It updates `pages.page_status`, sets `page_is_disabled = "true"` on every block with `id_of_page_i_belong_to = page_id`, and inserts the uncommitted diff.
- web_interface `LocalPages` gained `is_disabled: bool`. Menu's `For` loop filters out pages where it's true.
- `ui_actions::disable_page` returns `Result<(), CqrsErr>`. Before doing anything it reads `every_block_in_existence.page_is_disabled` for the page and returns `Ok(())` if any row is already `"true"`.
- `db_helpers_for_web_client::get_title_and_id_of_all_menu_pages` now uses `SelectArguments::Three` with `PAGE_IS_DISABLED = "false"` as the third condition.
- `create_new_page`, `insert_three_pages`, and `disable_page` no longer swallow errors. They return `Result` and the callers show a popup.
- Many Leptos warnings silenced with `get_untracked` / `with_untracked` where the code was reading signals outside a reactive context.

new context learned this session:

refresh was broken: disabling a page worked until reload; after reload the id or page_status read came back wrong, which broke disable too. Fixed since.

disabling a page twice used to panic (`destruct_db_col` on `page_status`). The `is_disabled` pre-check should stop that. The popup `DbErrorContainer(IllegalInput("illegal"))` still appeared at least once after that check was added. Cause not confirmed.

"illegal" is what `schema_helper.rs`'s `try_destruct_db_col` returns when a Col isn't the type the schema expects for that column. Every impl's match arm ended with `_ => Err("illegal")`. `destruct_db_col` calls `.expect()` on that Err, which is where the panic came from. cqrs now calls `try_destruct_db_col` and propagates the error instead.

user is overwhelmed by the code structure. Menu holds `LocalPages` and passes it down to `PageEdits`. Each button in `PageEdits` does its own db call (builder -> executor -> db_helper -> db), so the flow is spread out and hard to hold in the head. Idea floated: make each button its own component, co-locate its builder and executor calls, accept the tight coupling.

Monday, 5 October 2026
======================

changes since last write:
- yrs: create_bookmark_of_synced_state renamed to create_bookmark. Now on BossOfYrs (as a free fn), YrsActivePages, and YrsBacklinks.
- yrs: generate_diff_snapshot added as a method on YrsActivePages and YrsBacklinks, matching the free fn on BossOfYrs.
- z_db: delete_row_where added. sql_builder generates DELETE FROM ... WHERE ..., and refuses SelectArguments that resolve to nothing (refuses unbounded delete). End to end: sql_builder, black_magic.
- cqrs builder: delete_page in page.rs. Takes page_id, boss, session_id, and the active_pages blob. Returns EverythingForDeletePage (pages_update + uncommitted_diffs).
- cqrs executor: delete_page_requires_three_db_actions still has the old delete-row code. Not yet updated.

new context learned this session:

"delete a page" is not a delete. Nothing gets removed. The pages row stays, the every_block rows stay. The page just gets marked inactive in the active_pages blob, and (once it exists) the every_block rows get an inactive flag too. The old executor code did hard deletes; that's wrong for this project.

active_pages is not its own table. It's a yrs doc, serialized, stored in the tbl_pages.PAGE_STATUS column. Load it via YrsActivePages::new(blob), and write it back by editing the PAGE_STATUS column on the pages row.

every_block_in_existence has no inactive column yet. Columns are: is_title, is_part_of_main_menu_page, content, my_id_as_given_by_yrs, id_of_page_i_belong_to, position. Adding "inactive" means a new column plus a migration.

three columns want a yrs blob written to them and each wants a different source. pages.BLOBBED_PAGE is the page's own yrs doc snapshot. pages.PAGE_STATUS is the active_pages blob. uncommitted_diffs.snapshot_of_edit is the diff since a bookmark. They look alike but aren't.

the delete_page flow needs both blobs. The active_pages blob (updated, page marked inactive) goes into pages.PAGE_STATUS. The diff from active_pages goes into uncommitted_diffs.snapshot_of_edit. No BLOBBED_PAGE change.

Saturday, 3 October 2026
=========================

changes since last write:
- client_table_blueprints: get_table_name_*() fns replaced with TABLE_NAME consts in tbl_pages, tbl_backlinks, tbl_every_block_in_existence, tbl_uncommitted_diffs.
- z_db: delete_all_rows and count_rows added end to end. payload.rs, sql_builder, black_magic_extension, macro_core, worker.js, both db_helper.rs files.
- cqrs web_interface: call sites updated for TABLE_NAME (init.rs, db_helpers_for_web_client.rs, ui_actions.rs). do_delete_all_rows now async. delete_everything and insert_three_pages use spawn_local.
- checkbox callbacks: type is now Box<dyn Fn() -> Pin<Box<dyn Future<Output = ()>>>>>. run_all_seeds is sync and spawns each callback's future itself.
- web_interface/Cargo.toml: most deps now point at path = "..." instead of git. Original git lines commented above each.

new context learned this session:

a db command touches four files by hand. macro_core.rs in db_wrapper defines the method. worker.js maps the command string to it. And two db_helper.rs files declare the async fn: web_internal_db/src/db_helper.rs (this is what compiles into cqrs via the git dep) and db_wrapper/src/web_output/db_helper.rs (this is what the copy script grabs). Nothing enforces that the four agree. When a new command is added, all four have to be updated by hand. wasm-pack does not regenerate db_helper.rs or worker.js - only db_wrapper.js and db_wrapper_bg.wasm.

tell_worker_to_do now checks for the error path. The worker posts ['error', err.toString()] when a JS exception escapes a handler (wasm panic, thrown error). Slot 1 in that case is a string, not a Uint8Array. tell_worker_to_do checks slot 0 for the string "error" via response_is_error, and if so returns extract_error. That surfaces the worker's message instead of the misleading "response[1] was not a Uint8Array".

nightly changes hash daily. every workspace with a target dir built on the old hash fails every dep with "found crate X compiled by an incompatible version of rustc". Affects: z_db, client_table_blueprints, yrs, text_diff, love_letter, and the cqrs workspace root (which has its own target/). cargo clean in each, then rebuild.

SQLite allows only one write transaction at a time. BEGIN IMMEDIATE inside an already-open transaction fails with "cannot start a transaction within a transaction". insert_three_pages calls create_new_page three times in parallel and each one opens its own BEGIN IMMEDIATE, so two of three fail. create_new_page logs the error but keeps going, still pushing into local_pages, so the UI shows three pages and the DB has one. Either serialize the calls or wrap all three inserts in one outer transaction.

checkbox callbacks are async. run_all_seeds is a sync fn and spawns each callback's future itself. It can't be async, because CheckboxToCallbackMap holds non-Send closures that can't survive an await boundary in a spawn_local'd future, and RwSignal::new refuses non-Send inner types, so it can't be put in a signal either. When a non-'static, non-Send value needs to live inside an Effect, wrap it in StoredValue, not Rc and not a signal.

still true from before (no change):

the yrs crate is compiled for wasm, and wasm has no threads and no SystemTime::now(). That's why BossOfYrs::new takes a unix_time string - it can't ask the clock itself. Ids are built from that string plus an AtomicU64 counter plus a random part, so a boss only needs the time once at construction and every id after that derives from what it already holds.

anti_deadlock.rs has DEBUG_MODE = false. That's a global const, so it turns off deadlock detection on every target, not just wasm. Android would have wanted it. This was a quick fix to stop the wasm build from panicking on thread::spawn. The clean version is a cfg(target_arch = "wasm32") split, false on wasm and true elsewhere.

the browser db is a wasm build artifact committed into the repo. It lives in z_db/db_wrapper, built with wasm-pack, then copied into web_interface/zdb_web_output by update_hard_copied_z_db_web_output.sh. The copy overwrites worker_wrapper.js, which holds a hardcoded connection name. That name has to be changed back to "cqrs" after every copy. If two projects use the same name they share the same OPFS database.

the wire format is split by return type. Commands that return nothing send Ok::<(), DbError>(()) on success and Err::<(), DbError>(e) on error, and db_helper decodes them as Result<(), DbError>, so both cases parse. Commands that return data (get_data, list_tables, check_table and so on) send the bare output struct on success through finish_output!, and db_helper decodes them as the bare struct. On error, unwrap_or_bail! still sends Err::<(), DbError>(e), which the bare-struct decode can't read, so a failing data command shows up in the browser as a bincode decode error (CureFail) instead of the real DbError.

cargo prints "skipping duplicate package" warnings on every invocation. That's because /home/zakke/ProgStuff/ZakkeN is itself a clone of the Zakarias-Viinikka/ZakkeN repo, so cargo sees the same git URL at a local path and in its checkout cache. It picks one and moves on. Cosmetic, not a problem.

the builder and executor split isn't by purpose. It's by target. The builder prepares all the data and touches nothing outside itself, so it can run anywhere. The executor is the only one that reaches into web_internal_db, which is wasm-only. Same job, different constraints on where each half can run.

Saturday, 14 November 2026 (imp/export page scaffold)
=====================================================

New route `/imp_or_export` with view `ImpOrExport`, in
`leptos_components/imp_or_export/` (mod.rs re-exports, the component
lives in `imp_or_export.rs`). It is a placeholder — one `<div>` reading
"imp_or_export". Registered in `leptos_components/mod.rs` and in the
Routes list in `main.rs`.

Dev sidebar gained `ImpOrExportButton` (`sidebar_buttons/imp_or_export_button.rs`),
placed after an `<hr/>` below the drift group. It calls
`use_navigate()` and navigates to `/imp_or_export`.

The export work itself is server-side, not client-side. The web client
has no OS file access and a full dataset plus zip can exceed wasm heap,
so the client will ask the server to build the zip and the server does
the folder work with the files it already has. Server side: new
`Request::Export`, dispatched to
`allowed_requests/exp_and_import.rs::export_all_pages`. That function
clears and recreates `export_temp/` (relative to the server's launch
dir, next to `zakken.sqlite`), reads every page id, and per page writes
`export_temp/<page_id>.json` as a JSON array of
`{ content, metadata, frac_index }` blocks. `get_blocks_for_page` (the
blobbed_page -> blocks unpacking) and the final zip step are
`todo!()`s, human's to fill in.

Not built on the client side: the actual export request and the
download handling. The button only opens the page.
