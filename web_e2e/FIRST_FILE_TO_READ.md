# web_e2e

Written 2026-12-19.

Three layers. A Rust orchestrator builds the server and web app, picks ports,
wipes the temp db, spawns the server, serves the web app, runs pytest and
exits with its code. A Python tester (pytest + Playwright) drives the browser
and owns every assertion. The app and server are the real ones, never mocks.
`c r` runs everything.

## Where to look

Working on | Read
How it runs, ports, fixtures, narration, build fingerprint | `harness.md`
Expose methods, setup guard, popup log, db test ops | `app_test_hooks.md`
Which tests exist and what they assert | `tester/TESTS.md`
Planned but unwritten tests, deferred drift tests | `tests_to_write.md`
How to write tests: waiting, timeouts, debug reads | `how_to_write_tests.md`
Install and run commands, the venv rule | `requirements.md`
Audit findings (normal work now) | `/home/zakke/ProgStuff/ZakkeN/docs/2026_10_31_cqrs_and_server_audit_findings.md`
Template repo and its cost-time gotchas | `/home/zakke/ProgStuff/rust_practice/e2e_template_for_web_with_server/`
Live task list | `/home/zakke/ProgStuff/ZakkeN/todo.md`

## Decisions that stand

Assertions live in pytest; the orchestrator never judges a domain fact.
Server state is read from the db file, not a query endpoint: plain columns
directly from Python via `support/db.py`, blobs later through Rust returning
flat JSON. Raw SQL in tests is fine; schema drift fails loudly, and a new
unread column being invisible is accepted.

Two real browsers, no mock client: two Playwright contexts are two
independent clients (separate OPFS, user id, socket) against one server.

The audit findings are ordinary work, not calibration material. A test that
fails on one is a regression. Do not write expected-fail for it.

## Not built, or open

Blob-shaped db read (Rust with `rusqlite` reading `blobbed_page` /
`love_letter_sketch`, returning flat JSON for pytest) is not built.

The web app owns reconnect in a 1 s polling task. It cannot be tested end to
end without killing the server mid-test, which the orchestrator cannot do
from pytest. Options: expose the decision as a pure function, expose it via a
window event, or assert the loop does not misfire while `Connected`. The
browser "offline" event test waits on this.

`tester/tests/test_011_adopt/test_bootstrap_when_connected_arrives_late.py`
is a failing repro: bootstrap asks "may sync run?" before `Connected` settles
and is never retried; passing means a retry landed.

Migration on real pre-existing data (rows written by an older build, not by
`reset_to_version_0`) is not covered; tracked in `todo.md`.

Worth a test: `plexget_drift_version()` in `complex_state/` panics before the
cache is populated; the panic boundary (before login panics, after login
returns the version) is untested.

Deferred drift tests (4 to 11) are listed in `tests_to_write.md`. Cut on
markers has no test; it is Copy followed by Delete.

## Files

Source: `orchestrator/`, `tester/`, `local_cargo.sh`, `Cargo.toml`.
Related: `harness.md`, `app_test_hooks.md`, `requirements.md`,
`how_to_write_tests.md`, `tester/TESTS.md`, `tests_to_write.md`.
Does not matter: `.venv/`, `target/`, `__pycache__` folders, `.pytest_cache/`.