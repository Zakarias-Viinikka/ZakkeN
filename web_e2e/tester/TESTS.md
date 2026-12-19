# Where the tests are

Written 2026-11-30. A map, not a spec. Each test says what it asserts;
each is a link target so `docs/` and `STORED_AI_CONTEXT.md` can point
at one name instead of describing a test again.

Status = last run 2026-12-06, except `test_010`, which was re-run
2026-12-19 and passes: the fast-typing bug is fixed. `test_013` (markers)
was added and passes.

`test_010_typing_matrix.py::test_fast_typing_and_enter_keeps_every_block_exactly_the_word`
was added as a failing test and now **passes**: the fast-typing bug is fixed,
so it is a regression test. Before the fix, typing `hello` then Enter ten times with no pauses
leaves `['Grocery list', 'Milkhello', ..., 'helloh', 'elloh', 'elloh', ...]`
instead of ten `hello` blocks. It is the fast-typing corruption, written up
in `docs/typing_corruption.md` at the repo root; a pass after the fix makes
it a regression test.

The status line below was the last full run before that.
`expected fail` (unused now) marks a test whose job is to fail on a known
audit bug until that bug is fixed.

Two harness bugs were fixed the same day and are worth knowing about
before trusting any earlier `fail` in git history:

- The block helpers read `.value` and `setSelectionRange` on
  `div.ps-content`. Those are textarea APIs; the block is CodeMirror
  inside a div, so every test that went through `block_values` was
  reading `[None, None, ...]`. Six "fail, undiagnosed" results were
  this, not real bugs.
- The orchestrator's build fingerprint only hashed `web_interface/src`
  and `web_interface/css`, so editing a path-dep (yrs, text_diff, the
  viewer, the planner) left `dist` looking fresh and the old wasm kept
  being served. A test could fail against code that was already fixed.
  `main_for_building_the_web_app_build.rs` now walks path deps from
  `web_interface/Cargo.toml` transitively.

Two more holes in the same check, closed 2026-11-30. The hash was taken
after `trunk build` returned, so a file edited while trunk was compiling
got recorded as already built and the next run served wasm that never
contained it; it is now taken before the build and written on success.
And it did not cover the two `copy-dir` asset folders named in
index.html — `markdown_web_output` and `zdb_web_output` — which are
produced outside cargo by `./rebuild_markdown.sh` and the z_db copy
script, so rebuilding `cm_bridge.js` left the marker fresh and dist kept
the old bridge that `blocks.py` talks to. Both folders and the workspace
`Cargo.lock` one level up are tracked now. The
`android_e2e/orchestrator` copy of the file had drifted much
further (no path-dep walk at all) and is now identical.

## Fast typing (2026-12-01)

- `test_010_typing_matrix.py::test_fast_typing_and_enter_keeps_every_block_exactly_the_word` — types `hello` then Enter ten times into "Grocery list" with no pauses, then asserts ten blocks reading exactly `hello` and the seed blocks untouched. `pass` (fixed; it is a regression test now). Before the fix the first `hello` appended into "Milk" (Enter did not split) and the rest came out as fragments. This is the fast-typing class; see `docs/typing_corruption.md`. It uses `two_browser_stage` because the stage fixture is what closes the shared `page`, but only types into Brave.

## Single-client harness

- `test_000_register_if_necessary.py::test_register_if_necessary` — if on `/setup`, registers a random name and asserts the row in `registered_users`. Skips if already past setup. `pass`.
- `test_001_web_app_connects_to_server.py::test_show_popup` — fires `show_popup` and checks the toast text lands. Smoke for the expose-methods bridge. `pass`.
- `test_002_read_db_while_server_running.py::test_can_read_db_while_server_running` — opens the server db read-only mid-run and lists tables. Smoke for `support/db.py`. `pass`.

## Two clients, sync

- `test_003_two_clients/test_two_clients_after_wipe.py::test_two_clients_after_wipe` — wipes the server, resets and re-registers both clients, Brave inserts three pages, Edge receives them, Edge opens "Grocery list" and counts 6 blocks. `pass`.
- `test_005_remote_title_edit.py::test_remote_title_edit_shows_in_menu_of_a_client_that_never_opened_the_page` — Edge stays on `/Menu`, Brave renames the page, Edge's menu must show the new title without reloading. Regression for the `MENU_TICK` fix. `pass`.
- `test_007_drift/test_fresh_client_no_lonewolf.py::test_fresh_client_does_not_go_lonewolf` — a never-connected client must not enter lonewolf. `pass`.
- `test_007_drift/test_enter_lonewolf.py::test_enter_lonewolf_is_stable_and_stays_local` — deliberate lonewolf stays lonewolf, entering twice is a no-op, and an edit made while lonewolf stays local. `pass`. Was failing because `db/dev_actions.rs::enter_lone_wolf` had its own copy of the state rule, missing the `Lonewolf` and `LoggingIn` arms the drift module had; entering twice flipped to `LonewolfAndOffline`. Fixed by extracting `state_after_entering_lonewolf` into `drift/enter_lonewolf.rs` and calling it from both.

## Text editing

- `test_004_text_sync.py::test_replacing_a_selection_with_shorter_text_keeps_the_typed_text` — audit bug #1, `get_diff` dropped text when a selection was replaced by shorter text. Fixed 2026-11-30 in `text_diff/src/diff_logic.rs::get_diff`; `Replace` is emitted whenever both middles are non-empty, instead of choosing the branch by total string length. `pass`. Was the last failing test.
- `test_004_text_sync.py::test_edit_after_swedish_characters_lands_in_the_right_place` — audit bug #3, chars vs bytes vs UTF-16. `pass`. It was already passing at the 2026-11-30 rerun.

## Block and caret behaviour

All in `test_009_block_editing.py`. These exercise the markdown editor and the drag black box's write-back end to end. They are the first tests that touch block structure, so a failure here is a regression in the editor, the caret logic, or the black box.

- `test_enter_at_end_of_block_splits_into_a_new_empty_block` — caret at the end of "Milk", Enter, block count 6 → 7, empty block appears. `pass`.
- `test_enter_in_middle_of_block_splits_text_at_the_caret` — caret at 2 in "Milk", Enter, leaves "Mi" and "lk", caret at 0 of "lk". `pass`.
- `test_backspace_on_empty_block_removes_it` — Enter then Backspace, count back to 6, "Milk" survives. `pass`.
- `test_backspace_at_start_of_nonempty_block_merges_with_the_one_above` — Backspace at 0 of "Eggs", merges into "Milk" giving "MilkEggs", count 5. Then Backspace at 0 of "MilkEggs" (block above is the title) must do nothing. `pass`.
- `test_typing_at_end_of_block_appends_without_splitting` — typing "X" at the end of "Milk" gives "MilkX", count unchanged. `pass`.

## Markers

Three in `test_013_markers.py`, all on the Grocery list seed page, marker 1
at position 2 of "Milk" and marker 2 at position 2 of "Eggs", so the span is
"lk" then "Eg" across two adjacent blocks. The actions are clicked straight
from the special menu's marker widget (`support/markers.py::click_marker_action`
opens Ctrl+E and clicks Copy/Delete by name); since 2026-12-19 there is no
separate "Marker Menu" page — the widget shows the selection buttons itself
once both markers exist. On 2026-12-19 the three tests were failing because
the helper still clicked the removed "Marker Menu" button; they pass again.

- `test_copy_puts_the_selected_span_on_the_clipboard` — both badges drawn,
  both blocks carry a highlight and "Bread" does not, Copy from the marker
  widget, success popup, clipboard reads back exactly `"lk\nEg"`, page
  unchanged. `pass`.
- `test_delete_removes_the_selected_span_across_two_blocks` — same setup,
  Delete leaves "Mi" and "gs", both badges gone, block count still 6.
  `pass`.
- `test_copy_keeps_a_link_inside_the_span_as_raw_syntax` — inserts a link to
  "Ideas" at the end of "Milk", places the two markers, Copy; clipboard reads
  `"lk[[PageNav|...]]\nEg"`, raw syntax not the shown title. `pass`.

Cut has no test; it is Copy followed by Delete.

## Reconcile

- `test_006_reconcile/test_reconcile_client_only.py::test_reconcile_client_only` — client-only pages survive reconcile. `pass`.
- `test_006_reconcile/test_reconcile_edit_in_viewer.py::test_reconcile_edit_in_viewer` — the only test that edits inside the diff viewer. `pass`.
- `test_006_reconcile/test_reconcile_mismatched_page.py::test_reconcile_use_mine` — pick "Use mine" on a mismatched page. `pass`.
- `test_006_reconcile/test_reconcile_mismatched_page.py::test_reconcile_use_server` — pick "Use server's". `pass`.

## Migration

- `test_008_migration/test_migrate_from_version_0.py::test_migrates_the_seeded_version_0_pages` — reset to schema v0, reload, chain runs, three pages with `page_is_disabled` `false/false/true`. `pass`.

## Helpers, by what you want to do

- Type into a block, read a block's text, place the caret, read the caret — `support/blocks.py`. `BLOCKS` is `div.ps-content`; text and selection go through `window.cmBridge` with the `data-markdown-editor-id` attribute on that div.

  Three things in there fail loudly instead of passing quietly. `block_values` raises if a block has no editor id, or has one but no mounted `.cm-editor` behind it — the bridge answers `""` for an id it does not know, so `"" in values` used to pass for a block that was not there. `select_range`, `caret_to` and `caret_to_end` read the selection back and fail if it did not land where asked, because `setSelection` silently clamps and `focusKeepCaret` silently no-ops. And `report_js_errors_on_failure` fails on a clean exit too, not only when the body already raised, so a panic after the last assertion is caught.
- Open a page from the menu and count blocks — `support/blocks.py::open_page_from_menu`.
- Wait for the server to hold a new love letter — `support/fresh_world.py::wait_for_new_letter`, `wait_until_letters_settle`, `count_letters`.
- Two-client clean world — `support/fresh_world.py::fresh_world_with_three_pages`.
- Read client db state and titles — `support/client_db.py`.
- Fire a dev test event — `support/test_events.py`.

## Three things the helpers know that cost an afternoon each

`textarea.ps-content` does not exist. The markdown editor is CodeMirror inside a `div.ps-content`; text is not `.value`, and selection is not `setSelectionRange`. Use `support/blocks.py`.

`select_range`, `caret_to` and `caret_to_end` focus the editor *before*
setting the selection, and that order is load-bearing. CodeMirror reports a
caret only while the editor has focus, so a selection set first is never
reported and the app keeps whatever position it had; anything reading
`last_edit` then acts on a stale one. Found by the marker tests, where the
marker landed at the previous block's position.

Backspace at the start of the first non-title block does nothing by design. `on_merge_with_above` refuses when the block above is the title. A test that expects a merge there is testing the wrong thing.
