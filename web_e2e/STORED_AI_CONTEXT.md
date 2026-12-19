# web_e2e — stored AI context

Written 2026-11-01. Fresh AI: this file gives you the e2e picture. The human will hand you their workflow and style guides separately.

## What web_e2e is

Three-layer harness for testing `cqrs_state_synchronization/web_interface` against `zakken_server`, plus the test material that verifies the harness is worth something.

- **Orchestrator** (Rust, `orchestrator/`). Builds the server, builds the web app with trunk, picks free ports, wipes the temp db, spawns the server, serves `web_interface/dist` over HTTP, runs pytest (passing `WEB_APP_URL`, the plain base URL, and `SERVER_PORT` as env vars), kills the server, exits with pytest's exit code. Never asserts domain facts.
- **Tester** (`tester/`, Python + pytest + Playwright). Drives the browser. Owns all assertions.
- **Web app + server** — the real ones, not mocks. The server reads `zzpath` / `zzport` from args; the web app learns the port from an exposed method (below).

`c r` runs everything. `local_cargo.sh` prepends `.venv/bin` to PATH so pytest finds the right Python. Do NOT `source .venv/bin/activate` — a copied venv's activate script points at the original folder's Python, which causes headed `TargetClosedError` flakes while headless passes.

## How the port flows

The orchestrator picks a free port so `c r` can run twice without "port in use". The port is not in the URL.

The app boots at the plain base URL. With no `USER_ID`, `SetupGuard` redirects to `/setup`. The port is a row in the app's `key_value_storage` table (key `server_port`, default 3000), loaded by `init_all` into an in-memory cache. Py waits until the setup page has rendered (`username_input` visible), fires the exposed `set_port` event with the real port, then registers. That step is `support/setup_page.py::set_test_port`, the one place the tester sets the port: the `web_app` fixture and `bring_up_registered` both call it, and no test fires `set_port` itself. Nothing connects to the server until `USER_ID` exists, so the port only has to be set before registering.

Two traps. Never fire `set_port` before the setup page is rendered: `init_all` loads the stored port (or the 3000 default) and can overwrite the tester's value if the event arrives first. And the port row can be lost: `reset_everything` re-saves the current port, so it survives, but `reset_to_version_0` drops every table, so after its reload the port is back at 3000 until `set_test_port` runs again on `/setup` (`bring_up_registered` does that). `read_client_state`'s `port` field is now always the port number as a string, never empty.

Why not the URL: the router drops `?server_port=N` on the first in-app navigation. Anything reading the port later sees only the default (3000). That also "worked" in tests only because every test reloaded with the query string intact — masking both the port bug and the connect-on-fresh-run bug above.

## What was changed to make it work

In `zakken_server`: `personal_db_wrapper.rs` reads `zzpath <path>`; `server_core/main.rs` reads `zzport <port>`. Both panic on malformed flags. No test-mode flag — the orchestrator always passes `zzpath /tmp/zakken_e2e_world.sqlite` and wipes it (plus `-wal` and `-shm`) before spawning. Server log lines are prefixed `[server]`.

In `web_interface`:

- `owner_of_interacting_with_server/server_port.rs` — `get_port() -> u16` reads an in-memory `AtomicU16`. `load_port_from_db()` fills it from the `server_port` row in `key_value_storage` during `init_all` (a missing row is created with 3000). Async `set_port(n)` updates the cache first, then saves the row.
- `owner_of_interacting_with_server/core.rs` — `connect_to_socket()` returns early without a `USER_ID`; callable from the connect effect and from the exposed method.
- `leptos_components/setup_guard.rs` — redirect-to-setup component: no `USER_ID` and not on `/setup` goes to `/setup`.
- The old connecting gate, the `/custom_port_setting_page` route and `PATHS_THAT_SKIP_SETUP` are gone.
- `expose_methods_for_testing/` — four `method_*!()` macros: `show_popup`, `set_port`, `connect_to_socket`, `navigate`. Invoked once from `App`'s component body.
- `setup_page.rs` — `username_input` and `finish_setup_button` testids.

In `web_e2e/orchestrator/`: build server, build web app (skipped if `dist/` up to date), pick free ports, wipe temp db, spawn server, axum static serve, run pytest with `WEB_APP_URL` + `SERVER_PORT`. `main.rs` wires it.

## Tester layout

    tester/
      conftest.py      # fixtures
      pytest.ini       # testpaths = tests
      run_tests.sh     # prepends venv to PATH, runs pytest
      tests/           # test_*.py, numbered test_000_, test_001_, ...
      support/         # helpers, no test_ prefix
        db.py
        popup.py
        seconds.py
        setup_page.py

Fixtures in `conftest.py`:

- `browser` — Chromium, headless if `HEADLESS=1`.
- `page` — session-scoped, one window for the run. Attaches `load` / `framenavigated` / `console` / `pageerror` listeners and accumulates `js_errors`.
- `web_app` — session-scoped. `goto` the base URL (the app redirects to `/setup`), `set_test_port`, fire a popup. Returns the page. Registering is left to `test_000`.
- `web_app_url` — from `WEB_APP_URL` env var.
- `pause` — no-op when `HEADLESS=1`.
- `_no_js_errors_per_test` — autouse. Fails the current test if new JS errors appeared during it. Without this, pytest hides stdout of passing tests, so a panic during a passing test is invisible until a later test fails on the accumulated list.

`support/db.py` reads `/tmp/zakken_e2e_world.sqlite` directly: `get_path`, `connect_readonly`, `list_tables`, `query`. Read-while-running works.

`support/seconds.py` — `seconds(n)` converts to Playwright's millisecond timeouts.

`support/setup_page.py` — `on_setup_page`, `set_test_port(page, port=None)` (the one place the test port is set), `setup_page_register(page, name)`.

`support/popup.py` — `popup(page, message)`.

## Existing tests

- `test_000_register_if_necessary.py` — if on `/setup`, registers a fresh random name and asserts the row in `registered_users`. Skips if already past setup.
- `test_001_web_app_connects_to_server.py` — `test_show_popup` fires the `show_popup` event and checks `.pp-toast-title` (last) gets the text.
- `test_002_read_db_while_server_running.py` — opens the db read-only mid-run, lists tables, fires a popup with the count.

## Decisions made

Assertions live in pytest. The orchestrator never decides pass or fail on a domain fact. It builds, spawns, serves, runs pytest, tears down. Anything that says "this should be true" is in Python.

Server state comes from reading the db file, not a query endpoint. After pytest exits and the server is killed, open /tmp/zakken_e2e_world.sqlite and read whatever the test wants to check. Blobs need Rust to deserialize, so the shape is: Rust reads the db and returns flat JSON, Python asserts on the JSON. Plain columns can be read directly in Python. No new server endpoint needed. Partly built: plain-column reads work via `support/db.py`. Blob reads not built yet.

Raw SQL in Python tests is fine. The query is a snapshot of what the test author assumed the schema was. If the schema drifts, the test fails loudly and you investigate. The one drift raw SQL won't catch is a column being added — old queries still work, new data is invisible. Accepted.

Known bugs become test material, not fixes. The three-pass audit list stays unfixed. When the harness is up, the first thing it runs against is the audit's priority shortlist. Tests that fail on known-bug behavior prove the harness can detect bugs. Tests that pass mean the harness is blind to that bug. Either result is a calibration signal. Non-testable entries (server pruning, mutex poisoning) get fixed later, on their own.

Two browsers, not a mock client. Drop zakken_server/mock_client/ from the plan entirely. Two independent Playwright-launched browsers are two independent clients — separate OPFS, separate user_id, separate socket, separate login. Same server. Cross-client tests use both page fixtures. One-client tests still use just one. The second page fixture isn't built yet; add it when the first cross-client test needs it.

## What's pending

1. **Second browser fixture.** Add to `tester/conftest.py`, session-scoped like `page`. Cross-client tests use it.
2. **First e2e test against the audit findings.** Candidate: `get_diff` losing text on length-changing selection replace (`text_diff` finding #1). Single-client, provable, would answer "is the harness good enough" in one test.
3. **Blob-shaped db read.** Rust side with `rusqlite` reading `blobbed_page` / `love_letter_sketch`, returning JSON for pytest. Plain-column reads already work.
4. **Block-id helpers.** Web app blocks live in the drag black box, so DOM order isn't visual order. Sort DOM elements with `data-block-id` by `bounding_box().y`, or expose a read method from the box.
5. **Data-testids on elements.** Tests reference `.pp-toast-title`. Adding testids to the elements tests need makes selectors survive UI changes. Test the model (block ids, page ids), not presentation (button text, colour).

## Related docs

- `/home/zakke/ProgStuff/ZakkeN/docs/2026_10_31_cqrs_and_server_audit_findings.md` — the test-material list.
- `/home/zakke/ProgStuff/ZakkeN/todo.md` — "cqrs and server audit findings" section.
- `/home/zakke/ProgStuff/rust_practice/e2e_template_for_web_with_server/` — the template. Its `GOTCHAS.md` lists the cost-time issues.

## Update - 2026-11-05

Two browser fixture, drift gating, and the first cross-client test are in.
Everything below works. Test 003 passes end to end.

### Two browser stage

`support/two_browser_stage.py` — `TwoBrowserStage.launch(playwright, url)`.
Takes the shared Playwright instance (never starts its own; the sync API
forbids two). Launches two Chromium browsers (two OS windows, two OPFS,
two user_ids). Paints a coloured corner label on each ("BRAVE" blue,
"EDGE" red, top-right). Methods `make_brave_big`, `make_edge_big`,
`share_screen_with_edge_and_brave` reposition via CDP
(`Browser.setWindowBounds`). Test code uses `stage.brave` / `stage.edge`
as ordinary Playwright Pages.

Fixture in conftest: `two_browser_stage`. Registers both browsers via
`bring_up_registered` (below). Does NOT close on teardown, so the human
can inspect after the test.

### New helpers

`support/setup_page.py` — `bring_up_registered(page, port, name_prefix)`.
Handles two entry states: `/setup` (fresh context, or after reset_everything
or reset_to_version_0), where it calls `set_test_port` and then registers,
and `/Menu` (already registered). Waits for any in-flight reload before
deciding which state it is.

`support/client_db.py` — `read_titles(page)` (fires `read_titles` window
event, polls `window.__read_titles__`), `read_client_state(page)` (fires
`read_client_state` event, returns `{url, user_id, server_name,
drift_version, port, page_count}`).

`support/test_events.py` — `wipe_server`, `reset_everything`,
`insert_three_pages`. Fire the matching window events.

`support/popup.py` — `popup(page, msg)` (fires show_popup),
`assert_no_error_popups(page)` (reads `window.__popup_log__`, fails if
any entry has `kind == "error"`), `clear_popup_log(page)`.

`support/db.py` — adds `wait_until_server_has_pages(count)`.

`support/speed.py` + `speed_config.json` at `tester/` root — per-test
speed multiplier. Wait calls (`pause`, `speed.sleep`, `speed.budget`)
scale. Playwright timeout calls (`seconds()`) do NOT scale; timeouts are
failure detection, not pacing. See `how_to_write_tests.md`.

### New expose methods (web app)

In `expose_methods_for_testing/`:
- `wipe_server`
- `reset_everything`
- `insert_three_pages`
- `read_titles` → `window.__read_titles__`
- `read_client_state` → `window.__client_state__`

All registered in `expose_methods_main!()`.

`leptos_components/small_components/popup.rs` grew `show_error(msg)` and
a `log_popup_to_window` that appends `{kind, message}` to
`window.__popup_log__` on every popup. This is what
`assert_no_error_popups` reads.

### Bug fixes landing with test 003

- `dev_actions::insert_three_pages` now bumps `MENU_TICK` (previously
  went via reload to refresh the menu; the window-event path didn't).
- `handle_one` in the receiving worker bumps `MENU_TICK` on every
  successful apply (was gated on `outcome.changed`, which is false for
  pages that aren't currently open).
- `menu.rs` `For` key is `(db_id, title)` — was `db_id` alone, so a
  title going from `""` to `"Grocery list"` didn't re-render.
- `bring_up_registered` waits for the reload that `reset_everything`
  triggers before checking which entry state it's in.

### Orchestrator build check

`main_for_building_the_web_app_build` is now content-based, not
mtime-based. Hash of every tracked input lives in
`dist/.source_fingerprint`. If the hash matches, skip trunk. If not,
rebuild. mtime comparison was silently missing changes (atomic writes,
or a second `trunk serve` touching dist).

### How test 003 works

`tests/test_003_two_clients/test_two_clients_after_wipe.py`:
1. Brave wipes the server (both still on /Menu, both get kicked to
   /setup on next reload).
2. Brave resets, registers a new name. Edge resets, registers a new
   name. Both bootstrap from the empty server dataset.
3. Brave inserts three pages. Waits for the server to have 3.
4. Edge should receive them. Asserts `read_titles(edge)` returns
   `["Grocery list", "Work notes", "Ideas"]`.
5. No error popups fired on either side.
6. Clicks the "Grocery list" button on Edge, asserts the page opens
   with 6 `textarea.ps-content` blocks.

Popups are fired via `both(stage, msg)` at every numbered step
(`0/7` … `7/7`) so a watching human can follow along.

## Update - 2026-11-07

Audit-bug tests written, plus helpers, narration and speed changes.

### Tests and what they showed

- `tests/test_004_text_sync.py` has two tests. Both use the two-browser stage, even though only Brave edits, because the stage fixture closes the shared `page`.
  - Select `il` in "Milk", type `X`, reload, expect `MXk`. FAILS: the block comes back as `Mk`. Confirms audit #1 (`get_diff` loses text on a length-changing selection replace).
  - Type `åäö` at the end of "Milk", wait for sync, type `X` after it, reload, expect `MilkåäöX`. FAILS: the page dies with a yrs panic ("attempt to subtract with overflow", yrs-0.27.4 block.rs:1613) and the X never reaches the server. Confirms audit #3 (chars vs bytes vs UTF-16). Worse than lost text: the wasm instance is killed.
- `tests/test_005_remote_title_edit.py`: Edge stays on /Menu, Brave appends " v2" to the title block of "Grocery list", Edge's menu must show it without a reload. PASSES. Audit #6 is fixed. It is a regression test now.
- The two 004 tests are expected to keep failing until audit #1 and #3 are fixed. They are the bugs, not harness problems.
- Renaming from the menu isn't testable: the pen button has no click handler yet, so tests rename by typing in the title block of the open page.

### New helpers (tester/support)

- `fresh_world.py`: `fresh_world_with_three_pages(stage)` wipes the server, resets and re-registers both browsers, has Brave insert the three seed pages, waits for Edge to receive them, waits for the letter count to settle, then clears both popup logs. Also server-side waits that watch the db instead of sleeping: `count_letters`, `wait_for_new_letter(before, page, timeout_secs)` (table is `love_letters_from_clients`), `wait_until_letters_settle`, `wait_until_titles`, `count_users`, `wait_until_users_drop_below`.
- `blocks.py`: find blocks by text, never by position (`block_values`, `block_with_value`, `wait_for_value_in_blocks`), plus `open_page_from_menu`, `reload_and_wait_for_blocks`, `select_range`, `caret_to_end`. `watch_js_errors(page)` collects page errors and wasm panics for stage pages (the shared `page` fixture does this only for itself). `report_js_errors_on_failure` prefixes a plain sentence ("The app crashed (...)") to any failure when errors were seen.
- `narrate.py`: `say`, `say_both` (popup, then hold scaled by speed), `announce_result(stage)` (wrap the whole test; puts TEST PASSED or TEST FAILED: reason on both screens so a failure is never silent), `app_said(page)` (popups the app itself showed, appended to failure messages).
- Narration messages must start with a digit, "Setup", "Step" or "TEST". `app_said` uses that to tell them apart from app popups. Keep it when adding new narration.
- Popup text is plain language, no technical terms. The human asked for this. Test 003 still has its old popups and does not use `announce_result`.
- Stage tests call `stage.close()` as their last line, so browsers close on a pass and stay open on a failure for inspection.

### Speed

- `speed_config.json`: 000/001/002 at 0.1, 003 at 0.5, 004/005 at 1.5. The two-browser fixture's sleeps now go through `speed.sleep`. `test_000`'s db-poll deadline is a fixed 3 s: timeouts must not scale with pacing.

### App fix that landed with these tests

- `menu.rs` `create_local_pages` panicked when the Menu unmounted while a menu read was in flight (a disposed signal read after the async await). Now uses `try_get_untracked` and `try_set`. A disposed signal there means nobody is waiting for the result, so this isn't hiding errors. Other `spawn_local` tasks that touch component signals after an await may have the same issue; the JS-error check should flag them.

### Not done

- Drift-gating tests #10 and #11 were skipped: the web app doesn't use the lonewolf state yet. The deferred ones (4 to 8) still wait on reconcile.
- Next candidates: audit #2 (`Delete` combine), drag-then-edit snap-back (needs mouse-drag helpers), the rejected-letter queue block.

## Update - 2026-11-11

Reconcile e2e test, plus infrastructure cleanups.

### New test

`tests/test_006_reconcile/test_reconcile_client_only.py`. Walks the
full reconcile flow: fresh world → brave wipes the server → edge goes
lonewolf → brave resets and re-registers fresh → edge opens
`/reconcile` → edge clicks Finish → wait for Connected → navigate back
to `/Menu` → assert titles and server page count. Only client-only
pages are covered; the diff-viewer path (both sides have the same
page id with different content) isn't a test yet.

### Timeout variable

`support/timeouts.py` is new. `DEFAULT_SECS = 2.0` is the one number
every test uses. Two helpers: `ms()` for Playwright `timeout=`, `secs()`
for Python-side `timeout_secs=`. Every call site was migrated. If a
specific wait legitimately needs longer (e.g.
`_RECONCILE_FINISH_SECS` in `support/reconcile.py`,
`_SETUP_BUTTON_STABLE_MS` in `support/setup_page.py`), the constant is
defined beside the call site with a one-line comment saying why.

### New helpers

- `support/read_conn_state.py` — `read_conn_state(page)` and
  `wait_for_conn_state(page, wanted, timeout_secs)`. Fires
  `read_conn_state` window event, reads `window.__conn_state__`.
  Accepts one wanted value or a tuple. Catches "Execution context was
  destroyed" during reload and retries.
- `support/reconcile.py` — `open_reconcile` (fires the `navigate` event
  with `/reconcile`, because the dev-sidebar button is inside a
  slide-out panel and out-of-viewport clicks time out), `click_finish_reconcile`,
  `wait_for_reconcile_to_finish` (waits for CONN_STATE = Connected, not
  for the URL to change: the reload keeps the URL).
- `method_read_conn_state!()` on the web app, registered in
  `expose_methods_main!()`.

### Infrastructure fixes

- `orchestrator/src/main_for_running_the_tester.rs` forwards the
  caller's argv to pytest, so `c r -- -k test_xxx` works.
- `two_browser_stage.py` respects `HEADLESS=1`, and sets a default
  timeout on each page.
- `conftest.py` fixture now registers both browsers *before* firing
  the "Brave is signed in, now signing in Edge" popups. The old order
  had a popup fading over the setup button while Playwright tried to
  click it, which timed out at 2s.
- `read_titles`, `fresh_world`, `blocks`, `db`, `setup_page`,
  `reconcile` all use `timeouts.ms()` / `timeouts.secs()`.
- `speed_config.json` lowered: 003 from 0.5 to 0.3, 004/005 from 1.5
  to 1.0.
- `test_006` removed all `pause()` calls.

### Known test-organization issue

The `retry N` zap verb re-runs the *whole* chain even when only one
step failed. That means any subsequent step whose old-text already
matched from an earlier successful run will fail. The workaround is
to either send only the failed steps in a fresh chain, or re-order
so already-applied steps aren't in the retry set.

### Existing failures (unchanged, expected)

`test_004` still fails on the audit bugs (get_diff losing text, yrs
panicking on non-ASCII). Those are the bugs, not the harness.

## Update - 2026-11-12 (drift, reconnect, deliberate lonewolf)

Three new expose methods on the web app:

- `read_conn_state` — fires `read_conn_state` window event, reads
  `window.__conn_state__`. Helper:
  `support/read_conn_state.py::{read_conn_state, wait_for_conn_state}`.
  `wait_for_conn_state` accepts a single string or an iterable, and
  retries through "Execution context was destroyed" during reload.
- `enter_lonewolf` — calls the same action the dev-panel
  deliberate-lonewolf button does. Fires `enter_lonewolf` window
  event. Bumps the local drift version and flips to lonewolf (or
  lonewolf-and-offline).
- `bump_local_drift_version_and_reload` — already existed; forces a
  login mismatch on reload by writing a fake version and reloading.

All registered in `expose_methods_main!()`.

### Reconnect task

The web app owns reconnect now, in a 1-second polling task that reads
`ConnState` and asks the router to try again when offline. Server
side retry removed. This isn't directly testable end-to-end without
killing the server mid-test, which the orchestrator can't do from
inside pytest. Options for a follow-up: expose the decision
(`should_i_reconnect`) as a pure function, or a window event that
exposes it, or a partial test asserting the loop doesn't misfire when
`Connected`.

### complex_state pattern

`plexget_conn_state` / `plexset_conn_state` /
`plexget_drift_version` / `plexset_make_new_drift_version` in
`complex_state/`. `plexget_drift_version()` panics if the cache isn't
populated — only legitimate after login. Worth a test that exercises
the panic boundary: calling it before login panics, after login
returns the version.

## Update - 2026-11-13 (reconcile UI ported; viewer produces love letters)

The reconcile flow was ported to a new shape and now produces love
letters end to end.

### What changed in the app (context for future tester work)

- The viewer (`block_diff_viewer_leptos`) now takes pages-with-blobs
  and emits `ViewerOutput { kept_blocks, love_letters }`. It runs the
  whole sketch-to-letter chain internally on finish; callers never
  see sketches.
- `drift_guard_and_ops::reconcile_planner` is called from inside the
  viewer. Its entry is `turn_all_edits_into_love_letters`.
- The reconcile page's flow is now: chooser row → pick screen
  ("Use mine" / "Use server's") → inline viewer (Done or X) → back to
  chooser with a preview strip stored → Submit → review panel → "Send
  and finish" → wipe + reload.
- Client-only pages skip the chooser; they only appear in the review
  panel as `CreateNewPage` letters.

### New test

`tests/test_006_reconcile/test_reconcile_edit_in_viewer.py` — the
only test that exercises the edit path *inside* the viewer. Edge
edits the title to v2 in the page editor while lonewolf, opens
reconcile, picks "Use mine", edits the title to v3 inside the viewer,
clicks Done, closes with X, Submits, sends. Both clients and the
server must end with "Grocery list v3". This test proved the "viewer
remounts on Done and wipes the edit" bug; the fix is that
`ready_view.rs` writes `pair.last_output` directly instead of going
through `pairs_signal`.

The existing `test_reconcile_use_mine` / `test_reconcile_use_server`
in `tests/test_006_reconcile/test_reconcile_mismatched_page.py` were
rewritten to the new flow (chooser → pick → X → Submit → Send). Both
pass. `test_reconcile_client_only` stays the same story but the flow
is one step shorter (Submit → Send, no chooser).

### Helpers in `support/reconcile.py`

Everything was rewritten for the new flow. The old `.rp-card` selectors
are gone. New helpers:

- `open_reconcile(page)` — SPA-navigates and asserts the header.
- `click_chooser(page, index)` — clicks the numbered chooser button.
- `pick_side(page, label)` — "Use mine" / "Use server's".
- `click_done_in_viewer(page)` — Done (preview only, viewer stays open).
- `click_number_box_to_close_viewer(page)` — the blue numbered box in
  the toolbar. This is X. Triggers a finish and closes.
- `click_submit(page)` — opens the review panel.
- `click_send_and_finish(page)` — the confirm button. Triggers verify
  + send + wipe + reload.
- `wait_for_reconcile_to_finish(page)` — waits for ConnState to reach
  `Connected` again.
- `reconcile_one_mismatched_page(page, side_label)` — the whole
  sequence as a single call.

There is a second `[viewer finish]` after X on the same page. That is
by design: Done stores the letters, X re-runs finish (idempotent) and
closes. Do not treat the two finishes as a bug.

### Popup click-through fix (`web_interface/.../popup.rs`)

`.pp-row` used to have `pointer-events: auto`, which meant a toast
could intercept clicks aimed at a button underneath (Send and finish,
usually). Changed to `pointer-events: none`. Toasts are now
display-only — click-to-expand-modal, X dismiss, and hover-pause are
all gone. This also fixed an observed "toasts never fade" bug caused
by hover-pause holding them forever. If someone wants
click-to-expand back, it has to be reintroduced carefully (the
current shape is intentional for tests).

### Orchestrator fingerprint fix

`main_for_building_the_web_app_build.rs::tracked_inputs` only walked
`web_interface/src` and `web_interface/css`, so edits to path-dep
crates (viewer, planner, yrs, text_diff, love_letter, z_db) left the
marker "fresh" and the old wasm kept being served. Symptom: an app fix
didn't take effect even after a rebuild, and `rm -rf dist` was the
only workaround.

An earlier version of this note said the fix was to maintain literal
`repo_relative_dep_folders` / `z_db_relative_dep_folders` lists. Those
lists do not exist in the file, and by 2026-11-30 the fingerprint walk
had reverted to `web_interface/src` only. The 2026-11-30 fix walks path
deps transitively from `web_interface/Cargo.toml` itself, so there is no
list to maintain: `path_dependencies_in` parses each `Cargo.toml` for
`path = "..."` values, `collect_path_dependency_trees` recurses, and
cycle-safety is a `visited` set of canonicalised folders.

Two caveats. `{ workspace = true }` dependency inheritance is invisible
to the parser; if a path dep is ever declared through
`[workspace.dependencies]`, add its folder here by hand. And the parser
is line-based, not a TOML parse: any `path = "..."` value with an
absolute or `./`/`../` value is taken as a path dep. Works for this
repo; it would need real TOML if `web_interface/Cargo.toml` ever grows a
path-shaped `[lib]` or `[[bin]]` entry.

### Speed config

`tester/speed_config.json` now has entries for all four `test_006`
tests at `0.1`. `test_reconcile_edit_in_viewer` runs in ~20s at that
multiplier.

### Known issues (not fixed)

- ~~Headless mode flakes on `finish_setup_button`~~ Fixed. See the
  2026-12-14 update below.
- `test_004` still fails on the audit bugs (get_diff losing text,
  yrs panicking on non-ASCII). Those are the bugs, not the harness.

## Update - 2026-12-01 (fast typing corrupts block text)

`tests/test_010_typing_matrix.py` is the first test that types fast and
presses Enter repeatedly. It fails, and that failure is a real app bug, not
a harness problem: typing `hello` then Enter ten times with no pauses leaves
blocks reading `Milkhello`, `helloh`, `elloh`, `elloh`, ... instead of ten
`hello`s. The reading is that input arrives before the block or caret it
targets exists.

The write-up, including the Android equivalent and the decided direction (a
per-page input queue that every intent goes through), is
`docs/typing_corruption.md` at the repo root. Fixed since: see the
2026-12-19 update at the end of this file.

Two harness notes. The test uses `two_browser_stage` because the stage
fixture is what closes the shared `page`, and it only types into Brave.
`support/blocks.py::block_values` reads text through `cmBridge.getText`, so
a run that passes here still proves only what CodeMirror holds — the local db
read (`read_titles`) covers titles only, which is why the assertion is on
block text in the DOM rather than on the db.

## Update - 2026-11-30 (web schema v3 migration test)

The web client's schema versions live in
`client_table_blueprints/src/web_migrations/`: one file per version under
`schemas/`, the chain in `update_from_old_schema.rs`, and the entry point
`main_for_bringing_the_db_to_the_newest_schema_version.rs`, called once from
`web_interface/src/db/init.rs`. Version 3 renames `pages.page_status` (a yrs
blob) to `page_is_disabled` (text holding `"true"` / `"false"`).

A fresh web db is created at the current version, so the chain never runs on
one. Reaching an older db therefore needs a way to build one.

### New expose method

- `reset_to_version_0` (window event) →
  `db/test_ops_for_db.rs::reset_to_version_0`. Holds `WRITE_LOCK`, drains
  every table through
  `web_migrations::main_for_wiping_the_db_and_starting_at_version_0`,
  rebuilds the version0 schema, then inserts three pages by hand in the old
  shape: two with an empty `page_status` blob, one whose blob marks the page
  deleted. Then reloads, which is what runs the chain, so the migration is
  exercised through the same entry point a real old db would use.
- The seeded rows are built with `create_page`, so each carries a real
  `blobbed_page` and `version`. The version0 column names are written out as
  literals in `test_ops_for_db.rs` on purpose: version3 renames the column,
  so a constant would follow the rename and the seed would silently stop
  seeding the old shape.

### `read_client_state` grew a `pages` array

`pages` is now a list of `{page_id, page_is_disabled}`. The disabled value is
read as text, and a non-text column makes the read fail rather than return
something plausible. That is what makes the migration test meaningful: an
unmigrated db fails the read.

### New test

`tests/test_008_migration/test_migrate_from_version_0.py`. Reset to version0,
wait for the reload to land on `/setup` (the wipe takes `key_value_storage`
with it), register again, then assert three pages with flags sorted to
`["false", "false", "true"]`. Helper: `reset_to_version_0` in
`support/test_events.py`. `speed_config.json` entry at 1.0.

What it does not cover: the seeded rows are built by the app, not written by
a user on an older build, so "the migration works on real pre-existing data"
is still untested. Tracked in `todo.md`.

## Update - 2026-11-30 (build fingerprint holes, and the black box fixes)

The build fingerprint (orchestrator's `main_for_building_the_web_app_build`)
had three holes past the path-dep walk. All three failed toward stale,
which is the direction that makes a test pass against code that was
already wrong.

Hashed after building. `mark_build_fresh` recomputed the fingerprint once
`trunk build` returned, so any tracked file edited while trunk was
compiling got recorded as built when it was not. The next run saw a
matching marker and served stale wasm. The hash is now taken before
trunk runs and that same value is written on success, so a mid-build edit
leaves a mismatch and the next run rebuilds.

`markdown_web_output` and `zdb_web_output` were not hashed. Both are
`data-trunk rel="copy-dir"` in index.html and both are produced outside
cargo: `./rebuild_markdown.sh` writes the first (that is `cm_bridge.js`,
the bundle `support/blocks.py` drives), and the z_db copy script writes
the second. Rebuilding either left the fingerprint unchanged, so dist
kept the copy trunk made last time. Both folders and the workspace
`Cargo.lock` at `cqrs_state_synchronization/` are tracked now.

The `android_e2e/orchestrator` copy of the same file had drifted
much further — no path-dep walk, no asset folders, no lockfile — so a
path-dep edit never rebuilt the web app there at all. It is now
identical except for the module doc. Keep them in step.

Separately, in the black box: `apply_the_text_edit` is unaffected by the
`Replace` length question (remove-then-insert, so unequal halves are
fine, and `get_diff`'s byte conversion is character-based). The other
findings from that pass are recorded in `docs/editor.md` and
`docs/build_and_environment.md`.

### The audit list became ordinary work

Until 2026-11-30 the audit findings were kept unfixed on purpose so a
failing e2e run meant the harness worked. That question is answered, so
the list is now normal work and the user-visible entries are being
fixed. The status table is at the top of
`docs/2026_10_31_cqrs_and_server_audit_findings.md`.

What that means for new tests: a test that fails on an audit bug is now
a regression, not calibration. Do not write `expected fail` for one.

### Test helpers now fail instead of passing quietly

`support/blocks.py` grew three checks, covered in `tester/TESTS.md`.
The important one for future test work: `block_values` raises when a
block has a `data-markdown-editor-id` but no mounted `.cm-editor`, and
`report_js_errors_on_failure` now fails on a clean exit as well as on an
`AssertionError`. A wasm panic after the last assertion used to be
invisible.

## Update - 2026-12-14 (headless fixed)

`HEADLESS=1 ./local_cargo.sh run` passed all 28 tests; headed still passes.

There was no headless-only bug. The one failure was
`test_003_two_clients/test_two_clients_after_wipe.py`, which used `pause(2)`
as a synchronisation point between Brave's `insert_three_pages` and Edge
reading its titles. `pause` is a no-op when `HEADLESS=1`, so headless read
the titles before the letters had landed and headed got lucky by waiting.

The fix: `wait_until_titles(edge, SEED_TITLES)` there, and an
`expect(...).to_have_count(6)` for the block count instead of a sleep then a
one-shot `.count()`. Both retry on the real condition.

`setup_page.py` still waits on `document.fonts.ready` before clicking the
setup button. That comment blames the font swap; the font wait was never
the cause of the headless flake, but it is harmless and was left alone.

## Update - 2026-12-19 (server port is a db row)

The app no longer has the custom port page, the connecting gate or
`PATHS_THAT_SKIP_SETUP`. The server port is the `server_port` row in
`key_value_storage` (default 3000), cached in memory by `init_all`.

Tester side: `support/setup_page.py::set_test_port` is the one place the test
port is set. It waits for `username_input` to be visible (so `init_all` has
finished and cannot overwrite the port), then fires `set_port` with
`SERVER_PORT`. The `web_app` fixture and `bring_up_registered` call it. Tests
never fire `set_port` themselves.

`WEB_APP_URL` is the plain base URL. A fresh context loads it, the app
redirects to `/setup`, the tester sets the port and registers.
`reset_everything` keeps the port row. `reset_to_version_0` drops it, so
test_008 sets the port again through `bring_up_registered` on `/setup`.

### Reset world

`support/test_events.py::reset_world(page)` fires the `reset_world`
window event, which sends `Request::ResetWorld` to the server. The server
wipes its dataset, seeds the three pages itself and pushes
`TheWorldWasReset` to every connected client. The web client answers that
push by wiping its local pages, blocks, letters and drift version, then
reloading. It keeps its `user_id` and `server_user_name`, so on the
reload its saved name is unknown to the wiped server, and login falls
through to registering the same name again and pulling the three seeded
pages. The page does not land on /setup; the tester just waits until
`read_titles` shows the seed titles (the reload is asynchronous). What
the server does is in `docs/server.md`, the ResetWorld section.

### Fast-typing fix landed (noted 2026-12-19)

The fast-typing corruption from the 2026-12-01 update is fixed in the app.
`test_010_typing_matrix.py` passes and is now a regression test. The
2026-12-01 text above describes the bug as it was before the fix.
