# TODO

A list of open items. Each entry is one or two sentences and a path to the doc that holds the details.

## open

- **Audit findings are deliberately unfixed.** They are what the e2e harness should catch. Priority and full list in `docs/2026_10_31_cqrs_and_server_audit_findings.md`, short version in `docs/known_issues.md`.
- **Server drops edits for already-deleted blocks.** Plan is to hold them and later ask the user "want to look?". `docs/todo_details.md`.
- **Server has no schema migrations.** A server db created before the page_status -> page_is_disabled change still holds yrs blobs in that column. Recreate the db or write the migration. `docs/known_issues.md`.
- **Automated e2e from the template.** The template's state x action grid should become tests driven from the app. `docs/todo_details.md`.
- **Web e2e harness exists.** `complete_e2e/STORED_AI_CONTEXT.md` and `complete_e2e/tests_to_write.md`.
- **Android e2e.** Emulator + web + real server, adb only, no Appium. Tests 000-004 pass; the rest are specified and unbuilt. `android_app/docs/nov30_detailed_instructions_on_how_to_continue_work.md`, checklist in `android_app/docs/nov30android_plan.md`.
- **Feel-labs port.** Drag-reorder is the missing piece. `docs/todo_details.md`.
- **Visual effect labs.** The referenced files no longer exist; design noted in `docs/todo_details.md`.
- **Export / import / wipe / adopt / reconcile.** Wipe and reconcile built, import rough, adopt not started. `docs/combining_connecting_template_with_cqrs_and_server.md`.
- **web_interface cleanup.** Messy structure, needs a pass.
- **Undo disabling a page.** Hidden pages have no way back.
- **Pages inside pages.** Special-menu option is a stub on both clients.
- **Double space opens the special menu on Android.** Not started.
- **Android's own diff.** Can go away once `get_diff` is fixed. `docs/known_issues.md`.
- **Server test mode.** Hold one transaction open, roll back at teardown. `docs/todo_details.md`.
- **DB needs one owner.** Owner+handle pattern from `docs/coding_style.md`.
- **Wipe then reset gives "name already taken".** Small bug, not started.
- **Empty client plus someone else's push gives "start over fresh" error.** Web side; the Android side of this was tested and works.
- **Adopt racing with concurrent edits.** Written down for the adopt plan. `docs/known_issues.md`.
- **Offline on purpose.** A parked connection-state variant. `docs/todo_details.md`.
- **Research known bugs from similar apps.** Strategy for finding the ones you don't already know about. `docs/todo_details.md`.
- **Migration tests need real rows.** Current tests only exercise empty tables.
- **Template: bring it to the current vision.** Including dropping its connection-status enum. Not started.
- **Py tester in `rust_practice/`.** Move `zakken_spikes/py_lab` there. Both paths are stale.

## done

- **yrs freeze primitive.** `freeze_doc` / `freeze_doc_builder` under `yrs/src/yrs_wrapper/freeze_doc_main/`.
- **Android schema V6.** `pages.page_status` (BLOB) replaced by `pages.page_is_disabled` (TEXT). `android_app/docs/V6_page_is_disabled_fix.md`.
- **Android build is green.** Drift check, debug compile and release compile all pass.
- **Android special menu.** Keyword search, link-to-existing, insert at cursor.
- **Android on the PC emulator.** `android_app/docs/TESTING_ON_PC.md`.