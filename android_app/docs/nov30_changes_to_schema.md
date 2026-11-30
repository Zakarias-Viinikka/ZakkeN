# Nov 30 — pages.page_status became page_is_disabled

Checked against the code on 2026-11-30.

## What changed

`pages.page_status` was a Blob holding a serialized `YrsActivePages` doc. It is now
`page_is_disabled`, Text, holding the string `"true"` or `"false"`.

The meaning flipped as well as the type. The old blob recorded which pages were
*active*, and a page with no entry in it counted as active. The new column records
whether a page is *disabled*, so a newly created page writes `"false"`.

## Why the letter changed too

`LoveLetter::DisablePage` used to carry `snapshot_of_edit`, a diff against the
active_pages doc. With a single text column there is no doc to diff, so the field is
gone and the letter carries only `page_id`. `LoveLetterSketch::DisablePage` never had
the field, so it did not change.

`data_builder::disable_page` lost its `active_pages_serialized_form` argument and
returns a smaller `EverythingForDisablePage` (`page_id` plus the love letter). The
`client_love_letter.snapshot_of_edit` it writes is now empty; nothing reads it.

## Where the change lands

`client_table_blueprints::tbl_pages` — `PAGE_STATUS` is `SchemaColumn<String>`,
`new_table_pages` emits Text, `new_page_row` writes `"false"`.

`web_migrations::schemas::version3` — the read side of the migration. For every page
it decodes that row's own blob with `YrsActivePages` and writes the inverse as text,
then rebuilds the column as Text. A blob that fails to decode fails the migration.
Both the server and the client run their own migrations; a v2 database aborts instead
of guessing.

`web_interface` — `apply_disable` and `build_merge_disable` no longer read or merge a
status blob. `MergePlan.new_status` is gone; `set_page_disabled` now drives both the
column and the per-block mirror. `page_status_is_active` on the bootstrap path reads
text. `get_active_pages_blob` is now `get_page_disabled_from_pages_row` and returns a
bool.

`zakken_server` — `StoredPage.page_status` is a `String`, `insert_page` and
`update_page_status` take and write text, and `apply_letter` writes `"true"` directly
instead of merging a doc. `get_all_enabled_pages` already filtered
`page_status = "false"`, so it starts returning the right rows now that the column is
text. `server_protocol::PageRow.page_status` and `server_link::PageSnapshot.page_status`
are both `String`.

## The per-block mirror follows the page row

`every_block_in_existence.page_is_disabled` is a copy of the page's flag, and two
things write it: `mark_all_blocks_for_page_disabled` when a page is disabled, and
`insert_block_row` for each new block. The insert used to hardcode `"false"`, so a
block added to an already-disabled page — a remote edit that lands after the disable
letter — came in enabled, and `isPageDisabled` (which reads one row of the page, not
the pages row) could answer either way depending on which row it hit.

Fixed 2026-11-30 on both sides. The Rust executor reads the pages row in
`page_disabled_in_pages_row` and mirrors it; the Kotlin copy in
`executor/TableWrites.kt::insertBlockRow` calls `getPageIsDisabled(pageId)` and
overwrites the column value before the insert. `insertBlockRowAndGetId` is unchanged:
it only runs for a brand-new page, which cannot be disabled yet.

## Kotlin is stale

The generated Kotlin bindings under `android_app/app/src/main/java/rustlib/` and
`cqrs_state_synchronization/*/android_output/kotlin/` still describe the old shapes:
`disablePage` taking `activePagesSerializedForm`, `buildMergeDisable` taking three
arguments, `PageSnapshot.pageStatus` as a byte array. They regenerate from the Rust
with `build_all_android`. Do not hand-edit them.

## Not compatible with old builds

A client or server built before this change writes a blob where the new code reads
text, and the new migration refuses to convert a db it cannot decode rather than
guessing. Both sides have to be rebuilt together.
