# Import and export

Written 2026-11-29. The last check against the code was this session,
so this matches the code rather than the intent.

The older plan this replaces described a versioned JSON backup with a
backlinks section. What was built is a zip on the server's disk holding
one JSON file per page. There is no backlinks section, and there is no
format_version field.

## Export

Works, with two fixes outstanding.

Flow: the client sends Request::Export with no payload. The handler in
zakken_server's allowed_requests/exp_and_import.rs clears export_temp/
and export_temp.zip next to the server's launch dir, reads every page id
through operations_pages::get_all_pages, and for each page decodes the
stored blob with doc_from_snapshot, reads the blocks, and writes
export_temp/<page_id>.json as a JSON array of
{ block_id, content, metadata, frac_index }. frac_index is the block's
position in the decoded order, so it carries the ordering the blob has.
Then it zips the folder, copies the zip into ~/Downloads as
zakken_export_<date>.zip, and deletes both temporaries.

The client side is a button on /imp_or_export that sends the command and
pops a message on success or failure.

The two fixes:

- Disabled pages get exported. They should be skipped. That is the same
  function that decides which pages to write, so it is one place.
- is_main_menu_page is not written. The file carries blocks only, so
  nothing records which pages belong on the menu. Import depends on
  this.

## Import

Nearly done, blocked on is_main_menu_page above.

Flow: main_for_importing_pages_from_export_zip.rs takes a zip path,
flushes the batcher, takes the write lock, and inside one transaction
wipes tbl_pages, tbl_every_block_in_existence, tbl_client_love_letter
and tbl_seen_server_letters, then walks the zip in batches. Each batch
is a Request::ImportPages with the zip path, a cursor (after_page_id) and
a limit; the server sorts the zip's entries by name and returns the next
limit of them, reading from the zip rather than the db. The client
rebuilds each page through build_import_page and apply_merge_plan,
sorting blocks by frac_index first. On success it bumps MENU_TICK and
enters lonewolf.

The transaction is what makes a failed import harmless: the writes roll
back and the old data is still there.

Three things it does not do:

- It hardcodes every page as a main-menu page, because the export does
  not carry the flag.
- It does not enter lonewolf on failure. It should: mark the client as
  disconnecting before touching anything, so a failure cannot leave it
  half-trusting the server, and on failure roll back and enter lonewolf,
  telling the user to reconcile back. The reasoning is in
  sync_and_drift.md.
- Server errors are reported as yrs errors. That is a stopgap with a
  comment admitting it; the fix is a proper CqrsErr variant.

## Why import cannot just merge

Rebuilding a page from block text produces a new yrs lineage even when
the visible content is identical. Updates from the old lineage must
never merge into the new one, which is why import is local-only: it
writes no love letters and ends gated in lonewolf. From there the user
reconciles or adopts. The lineage rule is in sync_and_drift.md.

## Streaming

Import pulls the dataset in cursor batches rather than all at once,
and that batching is the reference for anywhere else that might need
streaming later. `GetAllYrsPages` still returns everything in one
reply, and was called out as the other place with the same problem.

## Android differs on purpose

Android import/export is local-only and does not use the server
(2026-11-30). It writes and reads one JSON file on the device through the
Storage Access Framework, in `android_app/app/src/main/java/z/zndroid/
importexport/`. It has the two fixes this file lists as outstanding for the
web export: disabled pages are skipped, and `is_main_menu_page` is
written. Import rebuilds each page from frozen blocks, which is a new yrs
lineage, so it ends gated in `NeedsReconcile` and the user must reconcile
back. Import refuses to run while a page is open. Debug-only route.

That makes Android a useful reference for the web side's two fixes, not a
second plan.

## What is not built

- is_main_menu_page in the export file, which unblocks import. (Android
  already does this; web does not.)
- Skipping disabled pages on export. (Same.)
- Lonewolf on import failure.
- A proper error variant for server refusals during import.
- A test that import and export hold up with a lot of pages.