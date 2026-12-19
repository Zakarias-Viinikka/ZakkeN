# web_e2e harness

Written 2026-12-19.

How the three layers run. What each layer owns is in `FIRST_FILE_TO_READ.md`.
Install and run commands: `requirements.md`. Test-writing rules:
`how_to_write_tests.md`.

## Orchestrator

Rust, `orchestrator/src/`. `main.rs` wires the `main_for_*` modules: build the
server binary, build the web app, find free ports, start the server, serve
`web_interface/dist`, run pytest, then kill the server and exit with pytest's
code. pytest gets `WEB_APP_URL` (the plain base URL) and `SERVER_PORT`.
Caller argv is forwarded to pytest, so `c r -- -k test_xxx` works.

The server runs against `/tmp/zakken_e2e_world.sqlite` (wiped, plus `-wal` and
`-shm`, before spawn) with `HOME=/tmp/zakken_e2e_home`, so exports land in
`/tmp/zakken_e2e_home/Downloads`, not the human's folder. Server log lines are
prefixed `[server]`.

## Build fingerprint

`main_for_building_the_web_app_build.rs` hashes every tracked input before
running trunk and writes that same value to `dist/.source_fingerprint` on
success, so an edit made while trunk compiles leaves a mismatch and the next
run rebuilds. Tracked inputs: `web_interface/src` and `css` through the
transitive walk, `markdown_web_output` and `zdb_web_output` (the two
`copy-dir` folders; both are built outside cargo), and the workspace
`Cargo.lock` one level up.

Path deps are found by parsing each `Cargo.toml` for `path = "..."` and
recursing, with a `visited` set against cycles. Two limits: `{ workspace = true }`
inheritance is invisible, and the parser is line-based, so a path-shaped
`[lib]` or `[[bin]]` in `web_interface/Cargo.toml` would need a real TOML
parse. `android_e2e/orchestrator` holds an identical copy of this file except
for the module doc; keep them in step.

## Port flow

The server port is the `server_port` row in the app's `key_value_storage`
table, default 3000, loaded into memory by `init_all`. The orchestrator picks
a free port and passes it as an env var, not in the URL: the router drops
`?server_port=N` on the first in-app navigation.

`support/setup_page.py::set_test_port` is the one place the test port is set.
It waits for `username_input` to be visible (so `init_all` cannot overwrite
it), then fires `set_port`. The `web_app` fixture and `bring_up_registered`
call it; no test fires `set_port` itself. A fresh context loads the base URL,
the app redirects to `/setup`, the tester sets the port and registers.
`reset_everything` keeps the port row; `reset_to_version_0` drops every table,
so after its reload the port is back at 3000 until `bring_up_registered` sets
it again on `/setup`.

## Tester

`tester/` is pytest + Playwright. `conftest.py` holds the fixtures:

- `browser`, `page` - one shared Chromium page for the single-client tests.
  The page collects `js_errors`; `_no_js_errors_per_test` fails a test that
  added any.
- `web_app` - the shared page loaded and port-set, not yet registered.
- `two_browser_stage` (session scope) - Brave and Edge. Both Chromium
  browsers launch once, one context each is opened once, both register once,
  then one `reset_world` starts the session on the seeded world. The fixture
  closes the shared `page` if it is up, and closes both browsers at the end.
  `support/two_browser_stage.py::TwoBrowserStage.launch` takes the shared
  Playwright instance (the sync API forbids two) and paints a corner label
  on each window; `open_contexts` opens the two pages once.
- `brave`, `edge` - `two_browser_stage.brave` / `.edge`, so a test asks for
  the page it uses instead of unpacking the stage.
- `pause` - scaled sleep, no-op when `HEADLESS=1`.

A test that needs the seeded three pages calls
`support/fresh_world.py::fresh_world_with_three_pages(stage)`, which sends
both pages to `/Menu` (a client left on `/MainContent/<old id>` would fail
to load the gone page after the reset reload), fires `reset_world` and waits
for both clients to show the seed titles; it is explicit, not automatic, and
ends with both pages on `/Menu`. A test that does not need a clean start
calls nothing. Tests use `two_browser_stage` for the layout methods
(`make_brave_big`, `make_edge_big`). `support/popup.py::popup` retries across
a navigation: `reset_world` reloads both pages, and a popup fired mid-reload
would otherwise throw "Execution context was destroyed".

Pacing and waiting: `support/speed.py` and `tester/speed_config.json` hold a
per-test speed multiplier for `pause` and `speed.sleep`; timeout calls use
`support/timeouts.py` (`ms()`, `secs()`) and never scale. Rules in
`how_to_write_tests.md`.

Narration: popups are plain language, no technical terms. Narration messages
must start with a digit, `Setup`, `Step` or `TEST`; `support/narrate.py::app_said`
uses that to tell them from app popups. `announce_result(stage)` wraps a whole
test and puts TEST PASSED or TEST FAILED on both screens. `say_both` fires a
popup and holds it scaled by speed.

## Files

Source: `orchestrator/src/*`, `tester/conftest.py`, `tester/support/*`,
`tester/speed_config.json`, `local_cargo.sh`, `tester/run_tests.sh`.
Related: `FIRST_FILE_TO_READ.md`, `requirements.md`, `how_to_write_tests.md`,
`tester/TESTS.md`.
Does not matter: `.venv/`, `target/`, `tester/.pytest_cache/`, `tests/.zed/`.
