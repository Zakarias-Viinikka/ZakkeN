# TODO

A list of open items. Each entry is one or two sentences and a path to the doc that holds the details.

## open

- **Live check that the layers agree.** client can verify sqlite and yrs match. currently doesn't have a "does client and server match check"

- **Audit leftovers.** The priority shortlist is closed. Still open from that file: same-page `move_block` loads a fresh boss so the open page's doc never learns about the move, and the unflushed-typing window in `refresh_open_page_if_matches`. `docs/2026_10_31_cqrs_and_server_audit_findings.md`.

- **Server has no schema migrations.** A server db created before the page_status -> page_is_disabled change still holds yrs blobs in that column. Recreate the db or write the migration. `docs/known_issues.md`.
- **Automated e2e from the template.** The template's state x action grid should become tests driven from the app. `docs/todo_details.md`.
- **Android e2e.** Emulator + web + real server, adb only, no Appium. The debug command bus and its step runner exist (`android_app/docs/E2E_ACTION_SYSTEM.md`); `test_007` and the full suite have not been rerun since it landed, and the editor tests fail on the typing corruption above. `android_app/docs/nov30_detailed_instructions_on_how_to_continue_work.md`, checklist in `android_app/docs/nov30android_plan.md`.
- **Feel-labs port.** Drag-reorder is the missing piece. `docs/todo_details.md`.
- **Visual effect labs.** The referenced files no longer exist; design noted in `docs/todo_details.md`.
- **Export / import / wipe / adopt / reconcile.** Wipe and reconcile built, import rough, adopt not started. `docs/combining_connecting_template_with_cqrs_and_server.md`.
- **web_interface cleanup.** Messy structure, needs a pass.
- **Undo disabling a page.** Hidden pages have no way back.
- **Android's own diff.** Done 2026-11-30: `PageSession.computeDiff` removed, `PageSession` calls `text_diff.getDiff` directly. Not re-verified on device yet. `android_app/docs/MISSING_AND_STALE.md` (2026-11-30).
- **DB needs one owner.** Owner+handle pattern from `docs/coding_style.md`.
- **Empty client plus someone else's push gives "start over fresh" error.** Web side; the Android side of this was tested and works.
- **Offline on purpose.** A parked connection-state variant. `docs/todo_details.md`.
- **Research known bugs from similar apps.** Strategy for finding the ones you don't already know about. `docs/todo_details.md`.
- **Migration tests need real rows.** Current tests only exercise empty tables.
- **headless pytests broken (i think that's the right word? the one where i cant see the tests being ran)
- **yrs might be using it's own frac stuff instead of the library. not sure if it's a wrapper or reimplementing logic
- **test for import/export
