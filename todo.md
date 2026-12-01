# TODO

A list of open items. Each entry is one or two sentences and a path to the doc that holds the details.

## open

- **Fast typing corrupts block text, on both clients.** Cause known on Android (two owners of the same text; Kotlin pushes a lagging copy back into CodeMirror). Web's cause is not settled. The direction is a per-page input queue that every intent goes through, then Android mirrors web's shape. `docs/typing_corruption.md`.

- **Live check that the layers agree.** Two parts: the client compares a page's yrs doc against its sqlite mirror and reports a disagreement, and the server answers a request asking "is this page the same as yours" so a client can check itself against the truth. Would catch a missed love letter or a stale block row without a test having to look for it.

- **Audit leftovers.** The priority shortlist is closed. Still open from that file: same-page `move_block` loads a fresh boss so the open page's doc never learns about the move, and the unflushed-typing window in `refresh_open_page_if_matches`. `docs/2026_10_31_cqrs_and_server_audit_findings.md`.

- **Server drops edits for already-deleted blocks.** Plan is to hold them and later ask the user "want to look?". `docs/todo_details.md`.
- **Server has no schema migrations.** A server db created before the page_status -> page_is_disabled change still holds yrs blobs in that column. Recreate the db or write the migration. `docs/known_issues.md`.
- **Automated e2e from the template.** The template's state x action grid should become tests driven from the app. `docs/todo_details.md`.
- **Web e2e harness exists.** `complete_e2e/STORED_AI_CONTEXT.md` and `complete_e2e/tests_to_write.md`.
- **Android e2e.** Emulator + web + real server, adb only, no Appium. The debug command bus and its step runner exist (`android_app/docs/E2E_ACTION_SYSTEM.md`); `test_007` and the full suite have not been rerun since it landed, and the editor tests fail on the typing corruption above. `android_app/docs/nov30_detailed_instructions_on_how_to_continue_work.md`, checklist in `android_app/docs/nov30android_plan.md`.
- **Feel-labs port.** Drag-reorder is the missing piece. `docs/todo_details.md`.
- **Visual effect labs.** The referenced files no longer exist; design noted in `docs/todo_details.md`.
- **Export / import / wipe / adopt / reconcile.** Wipe and reconcile built, import rough, adopt not started. `docs/combining_connecting_template_with_cqrs_and_server.md`.
- **web_interface cleanup.** Messy structure, needs a pass.
- **Undo disabling a page.** Hidden pages have no way back.
- **Pages inside pages.** Special-menu option is a stub on both clients.
- **Double space opens the special menu on Android.** Not started.
- **Android's own diff.** Done 2026-11-30: `PageSession.computeDiff` removed, `PageSession` calls `text_diff.getDiff` directly. Not re-verified on device yet. `android_app/docs/MISSING_AND_STALE.md` (2026-11-30).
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
- **headless pytests broken (i think that's the right word? the one where i cant see the tests being ran)

## done

- **yrs freeze primitive.** `freeze_doc` / `freeze_doc_builder` under `yrs/src/yrs_wrapper/freeze_doc_main/`.
- **Android schema V6.** `pages.page_status` (BLOB) replaced by `pages.page_is_disabled` (TEXT). `android_app/docs/V6_page_is_disabled_fix.md`.
- **Android build is green.** Drift check, debug compile and release compile all pass.
- **Android special menu.** Keyword search, link-to-existing, insert at cursor.
- **Android on the PC emulator.** `android_app/docs/TESTING_ON_PC.md`.
- **The audit findings.** Everything on the priority shortlist closed on 2026-11-30, plus most of the third pass: `get_diff` and the `Delete` combine rule, text offsets, the black box per-frame cost, drag writing `page.blocks`, first-run server link, `apply_blob`/`MENU_TICK`, the open transaction after a failed commit, a rejected letter blocking the send queue, delete keying on block id only, blocks on a disabled page, server mutex poisoning, the server exit code, and entering lonewolf twice. What is left is listed under `open`. `docs/2026_10_31_cqrs_and_server_audit_findings.md`.
- **A failed merge is recovered from.** Editing is locked during the merge and the open page's doc is discarded on failure so it rebuilds from the db. `docs/editor.md`.
- **The frac-order question.** Hex key order matches Fracindex order, and two blocks sharing a frac is harmless. Tests in `smart_frac_index/src/frac_core/main_for_verifying_that_hex_key_order_matches_fracindex_order.rs`, reasoning in `docs/known_issues.md`.