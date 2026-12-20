# db file guide

checked 2026-12-20

No operation deletes a page row. "Delete page" disables it (`ui_ops::disable_page`);
a block row can be deleted one at a time (`ui_ops::delete_block`). A page leaves
the main menu through `ui_ops::change_main_menu_status(page_id, false, _)`, which
writes two columns: `pages.is_main_menu_page` and the title row's
`every_block_in_existence.is_part_of_main_menu_page` (the one `menu.rs` and
`disabled_pages.rs` filter on; the other rows' copy is left alone because nothing
reads it). Same flag, two tables, so both are written or they drift.
`edit_title(page_id, new_title)` rewrites the title block's text through the yrs
doc like an edit from the open page.

---

## entry points the UI calls: ui_ops/

The facade the components call. Each fn takes the write lock through
`batcher_handle::run_exclusive`, runs builder -> executor, then
`main_send_unsent_love_letters()`.

- `pages.rs`: `create_new_page(title, is_main_menu_page)` returns the new page id;
  `create_new_main_menu_page()` is the old title-less variant;
  `disable_page(page_id, session_id)` and `enable_page(page_id, session_id)` flip
  the disabled state (both check the mirror table first, so a repeat is a no-op
  and does not bump `MENU_TICK`). `create_new_page` and `enable_page` bump
  `MENU_TICK`; `disable_page` does not, the caller updates the local list.
  `change_main_menu_status(page_id, in_main_menu, session_id)` sets the menu
  flag (guard: `is_main_menu_page`, the pages row, a repeat is a no-op), bumps
  `MENU_TICK` and kicks the sender. `edit_title(page_id, new_title)` diffs the
  title block against the page's yrs doc, bumps `MENU_TICK` and kicks the
  sender.
- `blocks.rs`: `add_block(...) -> block_id`, `delete_block(boss, block_id, session_id)`.
- `groups.rs`, `move_block.rs`, `move_group_cross_page.rs`: group and move
  operations. Not related to the menu.
- `mod.rs` re-exports everything.

The executor lives in
`executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db/src/page_executor/`,
the builder in `data_builder_for_operations_that_need_to_be_correct/`. Both are
outside this crate (CONTEXT.md).

---

## writes.rs

Lower level than ui_ops, no lock and no `main_send_unsent_love_letters`: called
from inside an already open transaction (the batcher). `edit_block`,
`edit_title_for_page`, `add_block_unflushed`.

---

## batcher/

Debounces yr edits before writing. `run_loop.rs` collects `PendingWrite` and
flushes after 500 ms idle or on an explicit `BatcherMsg::Flush`. `flush.rs`
takes `WRITE_LOCK`, opens one transaction and writes in order; consecutive edits
to one block are merged with `combine_getdiff_results`. A failed flush sets
`APP_LOCKED` and shows the corruption popup. `types.rs` holds `PendingWrite`
(only `Edit` and `AddBlock`) and `BatcherMsg`. Entry to the batcher is
`complex_state/batcher_handle.rs`.

---

## reads_wrapper/

Direct db reads, no yrs. Each file has its own `destruct.rs` helper.
- `menu.rs`: `get_all_menu_pages()`, title rows with
  `is_part_of_main_menu_page = true` and `page_is_disabled = false`.
- `disabled_pages.rs`: the opposite filter, split into menu / non-menu.
- `pages.rs`: page rows, the yrs blob, `get_page_is_disabled` (mirror table, not
  the pages row, see the doc comment), `is_main_menu_page` (pages row, the guard
  for `change_main_menu_status`).
- `blocks.rs`, `search.rs`: block content and fts5 search.

---

## key_value_storage_db_actions.rs

Get/set/delete on `tbl_key_value_storage`: `user_id`, `session_id`,
`drift_version`, `should_i_drift_popup`.

---

## cached_ids.rs, init.rs, yrs_errors.rs

`cached_ids` holds the session and user id as globals; `current_session_id()`
panics if `init_all` has not run. `init.rs` runs the schema migration, bumps the
session id, loads the server port, loads the user id. `yrs_errors.rs` builds a
`CqrsErr` carrying err_msg, method and file.

---

## the rest

- `write_lock.rs`: one-writer-at-a-time lock. Every ui_op takes it. Never call
  `flush_now()` while holding it. Read the module doc before adding a write path.
- `main_send_unsent_love_letters.rs`: kicks the sync task; no-op when
  `sync_may_run()` is false.
- `dev_actions.rs`, `test_ops_for_db.rs`: dev only.

---

## files

Sources: everything in this folder. Related:
`web_interface/src/complex_state/batcher_handle.rs`,
`executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db/`,
`data_builder_for_operations_that_need_to_be_correct/`, `CONTEXT.md`.
Not needed: the android app.