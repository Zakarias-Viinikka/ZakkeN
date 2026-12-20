# data_builder

checked 2026-12-20

## why receiving lives here

The executor is the one that touches the db. Operations the app starts have a builder here that makes the `EverythingFor...` the executor takes.

Receiving a love letter uses the db executor too, so it needs the same pair. That half is the folder `receiving_love_letter_ops/`. Each letter kind has its own `EverythingFor...` there, and its own executor in `page_executor/`.

---

## files

- `add_block.rs`, `delete_block.rs`, `edit_block.rs`, `edit_block_meta.rs`, `create_group.rs`, `move_group.rs`, `remove_group.rs`, `move_block.rs`, `create_page.rs`, `disable_page.rs`, `enable_page.rs`, `change_main_menu_status.rs`: one per op the app starts.
- `receiving_love_letter_ops/`: receiving side, one file per letter kind. `change_main_menu_status_from_received_letter` is one of them; it carries `page_id` and `is_main_menu_page`, no snapshot.
- `shared.rs`: `PagesUpdateCtx`, `ClientLoveLetterInsertCtx`.
- `diff_result_to_text_edit_conversion.rs`: `DiffResult` -> yrs text edits.
- `uniffi_exports.rs`: same builders for android, error type `BuilderErr`.
- `lib.rs`: plumbing only.

---

Sources: this folder and `receiving_love_letter_ops/`. Related:
`executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db/src/page_executor/`,
`love_letter/src/sketch.rs`. Not needed: `web_interface` components.
