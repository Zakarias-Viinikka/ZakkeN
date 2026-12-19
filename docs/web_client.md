# Web client

Written 2026-11-29 from the docs it replaces. The last real check
against the code was 2026-11-14. Touched 2026-12-01 for the fast-typing
corruption note under "Markdown and the editor".

The block UI - drag container, CodeMirror editor, caret, special menu -
is in editor.md. Sync states and drift are in sync_and_drift.md.

## Where it lives

cqrs_state_synchronization/ is the client workspace. It has three
members plus error_stuff:

- data_builder_for_operations_that_need_to_be_correct - the builder.
  Pure, runs on any target. create_page, edit_block, disable_page,
  add_block, delete_block, move_block and move_block_to_another_page
  each return a ctx struct holding everything the executor needs.
- executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db -
  the executor. Reaches into web_internal_db, so it is wasm-only. Each
  operation wraps in a transaction, or joins an outer one if there
  already is one, through start_transaction_if_not_in_one!.
- error_stuff - the shared CqrsErr. Its name collides with the server's
  error_stuff crate; they are different crates.
- web_interface - the Leptos CSR app.

The split is by target, not by purpose. The builder touches no db, so it
can run and be tested anywhere.

## web_interface

Routes: / and /Menu (the page list), /MainContent/:page_id (one page),
/DbGui (the orm, from web_internal_db), /setup (first-run username),
/reconcile (dev sidebar only), /imp_or_export (placeholder).

The server port is a row in key_value_storage under the key
server_port, default 3000. server_port.rs caches it in an AtomicU16:
load_port_from_db runs in init_all, set_port updates the cache then
writes the row, and get_port returns the cache. The exposed set_port
window event calls set_port; the e2e tester fires it on /setup.

App in main.rs gates the whole router behind table creation so a direct
URL load does not race the tables.

src/ layout:

- page_state.rs - Page (one page's whole live state: page_id,
  boss_of_yrs, blocks, page_state, preload_request, preload_response),
  PageLoadState, OpenPages (page1 plus an RwSignal<Option<Page>> page2).
  OpenPages is provided as context in main.rs and read anywhere with
  expect_context::<OpenPages>().
- complex_state/ - one file per piece of state created in one place and
  touched by many. The convention is a global getter and setter with the
  plexget_ / plexset_ prefix. conn_state.rs, drift_version.rs, rows.rs
  (BlockRow), caret/.
- db/ - reads_wrapper/, writes, batcher/, ui_actions,
  main_send_unsent_love_letters.rs, write_lock, key_value_storage_db_actions.
- leptos_components/ - main_content/ (MainContent, page_loading_logic,
  caret_owner, callbacks/), special_menu/, menu, imp_or_export.
- bbox_drag_reorder_container/ - the block UI. See editor.md.
- owner_of_interacting_with_server/ - everything that talks to the
  server. See below.
- expose_methods_for_testing/ - window events the e2e harness dispatches.

local_cargo.sh at the workspace root makes c c run --workspace --exclude
web_interface. web_interface still checks on trunk save.

## The db layer

reads_wrapper/ holds read functions, including search.rs which does the
fts5 page-title search the special menu uses. writes/ holds write
helpers. ui_actions/ is where a verb's builder and executor meet: an
entry point that flushes and then runs both. Every ui_actions entry
point that writes calls flush_now() first, except edit_block, which is
the flush target.

write_lock serialises every write entry point, the batcher flush and
the apply path. That closes the look-then-act hole a poll-for-open-
transaction idea would have had.

Batcher (db/batcher/): BatcherHandle::spawn_task_and_get_handle()
creates the channel, spawns the run loop on spawn_local, and returns the
handle. The pending list is the run loop's own Vec<PendingWrite>, not a
shared signal. BatcherMsg is Push(PendingWrite) or Flush { reply }.
push_edit and push_add_block send a Push; flush_now sends a Flush and
awaits a oneshot. The queue is an enum of Edit and AddBlock entries run
in order, so a split writes the old block's trim and then the new
block's add in one transaction.

On failure the whole batch rolls back, APP_LOCKED flips to true, and a
popup tells the user to copy what they need and refresh. APP_LOCKED is
only ever set once per session.

## How a page loads

A page loads from three places in order: preload, offline, server.
Preload is the first blocks already in memory from predictive loading.
Offline is the local db, always read first regardless of connectivity.
Server is asked only after the first two and only when connected.

PageLoadState has Loading / PreloadLoaded(usize) / Loaded / Online /
Offline / LoadFailed. A page is not usable for applying edits until it
is Online: edits from other clients land in Online, so that is the
natural boundary.

Going online: ask the server for the page's hash. If it matches local,
transition without transferring the page. If it does not, ask for the
whole page and replace the local copy.

The sequence is two effects per page. One matches on page_state, calls
preload_pages / load_offline / load_from_server for that step, and the
resulting state change fires it again for the next step. The other
watches preload_response; when it flips to Some it sets the blocks and
moves to PreloadLoaded(count). preload_pages currently seeds an empty
preload_response because no preloader exists yet; that fallback goes
away when the preloader does.

The whole load path is owned by one struct created in main and passed
around. Callers talk to that struct.

## Talking to the server

client_internals/shared_internals owns both the socket and the router.
Router::new(url, on_love_letters, on_conn_status) returns a
RouterHandle; Router itself is private. Per-target socket code lives in
socket_web.rs / socket_android.rs, so Router::new is identical for
either. Request building lives here too: a ClientCommand enum with one
variant per verb, one build_*_request per command, and a
build_request(ClientCommand) dispatcher. The web app's router_handle
only holds the handle in a OnceLock and calls send_request; it does not
know what a command means. Adding a command is a variant, a builder
function and one match arm.

RouterHandle::send returns ServErr, so a caller can match on
DriftVersionMismatch. The router forwards every spontaneous server push
into a channel; owner_of_spontaneous_messages_from_server matches on the
variant - love letters go to the receive task, the drift-changed push
enters lonewolf, and TheWorldWasReset runs
wipe_local_and_pull_from_server then reloads the page.

web_interface/src/owner_of_interacting_with_server/ holds the
connection lifecycle:

- main_for_login_and_registration.rs - register, then fall through to
  login on ERR_USER_ALREADY_EXISTS.
- main_for_receiving_spontaneous_love_letters_from_server.rs - the
  receive worker. It re-runs login on every reconnect, not just the
  first, because each new server-side socket starts with no user
  attached.
- main_for_applying_love_letter_from_server_to_app.rs - one letter
  merged into the boss plus the mirror.
- send_unsent_love_letters_to_server_if_there_are_any.rs - the sender.
- main_for_reconnecting_automatically/ - a one-second polling task that
  calls attempt_reconnect when ConnState is one of the offline states.
  The retry loop used to live in shared_internals, which was web
  behaviour in a crate named shared; it was moved here.
- two_tab_guard.rs - the two-tab lock.

Read receipts: tbl_seen_server_letters tracks received ids and is
written before the ack, so a redelivered letter is acked without being
applied twice.

## Block order

Order comes from a fractional position on every block, in both yrs and
the db mirror. Reads sort by (frac_position, block_id). smart_frac_index
makes the strings. move_block writes a new position rather than
deleting and reinserting.

## Markdown and the editor

All in editor.md, except one thing worth saying here: fast typing plus
Enter corrupts block text on web the same way it does on Android, though
by a different mechanism (Android's is a second copy of the text being
pushed back into CodeMirror; web's was input arriving before the block or
caret it targets exists). Fixed 2026-12-01 by a per-page input queue that
every keystroke, key and caret move goes through, now mirrored on Android.
See `docs/typing_corruption.md`.
