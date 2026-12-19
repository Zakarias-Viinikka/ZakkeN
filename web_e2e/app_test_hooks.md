# What the app and server expose for e2e

Written 2026-12-19.

The hooks the tester drives. The authoritative list of expose methods is
`expose_methods_main!()` in `web_interface/src/expose_methods_for_testing/`;
`tester/support/test_events.py` and `client_db.py` wrap the window events.

## Server flags

`zakken_server`: `personal_db_wrapper.rs` reads `zzpath <path>`,
`server_core/main.rs` reads `zzport <port>`. Both panic on malformed flags.
There is no test-mode flag.

## Web app

- `server_port.rs` - `get_port()` reads an `AtomicU16`; `load_port_from_db()`
  fills it from the `server_port` row during `init_all` (missing row is
  created at 3000); async `set_port(n)` updates the cache, then the row.
- `owner_of_interacting_with_server/core.rs` - `connect_to_socket()` returns
  early without a `USER_ID`.
- `leptos_components/setup_guard.rs` - no `USER_ID` and not on `/setup`
  redirects to `/setup`. There is no custom port page and no connecting gate.
- `expose_methods_for_testing/` - `method_*!()` macros, invoked once from
  `App`'s body. Known ones: `show_popup`, `set_port`, `connect_to_socket`,
  `navigate`, `wipe_server`, `reset_everything`, `insert_three_pages`,
  `read_titles`, `read_client_state`, `read_conn_state`, `enter_lonewolf`,
  `clear_stored_drift_version`, `bump_local_drift_version_and_reload`,
  `reset_to_version_0`.
- Reads write to window globals: `read_titles` -> `window.__read_titles__`,
  `read_client_state` -> `window.__client_state__` (`url`, `user_id`,
  `server_name`, `drift_version`, `port`, `page_count`, `pages` =
  `[{page_id, page_is_disabled}]`), `read_conn_state` ->
  `window.__conn_state__`.
- `popup.rs` - `show_error(msg)` and a `log_popup_to_window` that appends
  `{kind, message}` to `window.__popup_log__`. Toasts are display-only:
  `.pp-row` has `pointer-events: none` so they cannot intercept clicks.

## Db test ops

`web_interface/src/db/test_ops_for_db.rs::reset_to_version_0` holds
`WRITE_LOCK`, drains every table through the migration wipe, rebuilds the
version 0 schema, seeds three pages in the old shape (built with
`create_page`; old column names written out as literals so a rename cannot
follow them), then reloads, which runs the migration chain. Web schema
versions live in `client_table_blueprints/src/web_migrations/` (files under
`schemas/`, chain in `update_from_old_schema.rs`, entry point called from
`web_interface/src/db/init.rs`). Version 3 renames `pages.page_status` to
`page_is_disabled` (text `"true"`/`"false"`). `read_client_state` reads the
flag as text and fails on a non-text column, which is what makes an
unmigrated db fail the read.

`reset_world` sends `Request::ResetWorld`; the server wipes its dataset
(users included), seeds three pages and pushes `TheWorldWasReset`; the
client wipes local pages, blocks, letters and drift version, then reloads,
keeping `user_id` and name. A reconnect that races the wipe's reload can
re-register the same name first; `login()` in
`main_for_login_and_registration.rs` retries the register once after 500 ms
on `AlreadyRegistered` before falling back to the "already taken" error.
Server side: `docs/server.md`, ResetWorld section.

## Files

Source (web app, under
`cqrs_state_synchronization/web_interface/src/`): `owner_of_interacting_with_server/server_port.rs`,
`owner_of_interacting_with_server/core.rs`, `leptos_components/setup_guard.rs`,
`leptos_components/small_components/popup.rs`, `expose_methods_for_testing/`,
`db/test_ops_for_db.rs`, `db/init.rs`.
Source (server): `zakken_server/.../personal_db_wrapper.rs`,
`server_core/main.rs`.
Related: `harness.md`, `tester/support/test_events.py`,
`tester/support/client_db.py`, `tester/support/read_conn_state.py`.
