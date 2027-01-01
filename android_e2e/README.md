# android_e2e

Cross-client end-to-end tests: the real `zakken_server`, the real web client
in Playwright, and the real Android app on an emulator, all against one
server. Android is driven over adb only — no Appium.

## Two suites live here

- `tester/` — the live suite. Run it from this folder with
  `./local_cargo.sh run` (or `c r`). A Rust orchestrator in `orchestrator/`
  builds the server and the web app, picks free ports, wipes the world db,
  spawns the server, serves `web_interface/dist`, puts the emulator window
  on the left half, runs pytest and tears everything down.
- `manual_tests/` — the old Appium suite, kept for reference and still
  runnable through `./run-ui-tests.sh`. Do not add to it.

## Prerequisites

- Android platform-tools on PATH. Every adb call pins
  `-s emulator-5554`; the serial is a constant in
  `tester/support/android/adb.py` and callers cannot pass their own.
- The emulator from `../android_app/launch_emulator.sh`, booted and
  `sys.boot_completed`.
- A Python venv with `requirements.txt` installed, plus Playwright's
  Chromium.
- Appium is only needed for `manual_tests/`.

## Running

    cd ~/ProgStuff/ZakkeN/android_e2e
    ./local_cargo.sh run                    # everything
    ./local_cargo.sh run h                  # everything, no browser windows
    ./local_cargo.sh run -- -k test_008      # one test
    E2E_SKIP_ANDROID_INSTALL=1 ./local_cargo.sh run   # reuse the installed APK

The orchestrator refuses to run if something already listens on the dev
server's port; `E2E_ALLOW_DEV_SERVER=1` overrides that. It builds and
installs the debug APK unless `E2E_SKIP_ANDROID_INSTALL=1`.

## How Android is driven

Two layers, and the difference matters:

- One-shot commands over a debug broadcast receiver (`ping`, `pages`,
  `blocks`, `kv`, `conn_state`, `outbox`, ...). Each is one adb broadcast and
  costs 100–200 ms.
- The action system: `run_steps` carries a whole list of editor actions in
  one broadcast and the app paces them in-app. Use this for anything about
  typing, Enter, Backspace, delete or move. Per-command adb calls cannot put
  two edits inside one 500 ms batcher window.

`tester/support/android/app.py` is the Python side: `cmd`, `pages`, `blocks`,
`focus_block`, `run_steps`, `await_page_ready`, `await_block_text`,
`editor_state`, `kv_get`/`kv_set`, `enter_lonewolf`, `outbox_size`, plus the
step builders (`type_step`, `key_step`, `caret_step`, `clear_step`,
`delete_block_step`, `move_up_step`, `move_down_step`, `pause_step`).

The app-side reference for all of that is
`../android_app/docs/E2E_ACTION_SYSTEM.md`. `require()` skips a test when the
app lacks a command; `E2E_STRICT_CAPS=1` turns that into a failure.

## The support layer

`tester/support/` holds helpers and no tests:

- `world.py` — a known clean world: stops Android, wipes the server,
  re-registers the web client, optionally seeds three pages. The ordering is
  part of the API, because a connected Android client that sees a wipe goes
  lonewolf.
- `android/` — `adb.py` (the only door to adb, serial pinned, subcommand
  whitelist), `app.py` (the command bus client), `ui.py` (uiautomator dumps
  and taps), `logcat.py` (popups, crash markers, the server-url override
  line), `artifacts.py` (screenshot + ui dump + logcat on failure).
- `timeouts.py` — one default (2 s). Do not pad waits; if a specific wait
  legitimately needs longer, name a constant beside the call site.
- `setup_page.py`, `client_db.py`, `test_events.py`, `popup.py`, `db.py` —
  web-side plumbing over the app's exposed window events.

## Reading results

A failed test writes a screenshot, a ui dump and logcat into `artifacts/`.
`artifacts/latest` points at the newest run. Popups are read from logcat tag
`GlobalPopup` (an app toast renders behind dialog windows); any popup during
a step fails the test, info popups included. The app's own editor
instrumentation is on tag `E2EChanges`.

## Conventions

- Nothing here sleeps to "let the app settle". Wait for a fact: a command
  reply, a mirror read, a logcat line, a ui text.
- A test that is wrong gets reported to the human, not silently changed.
- Assertions live in Python. The orchestrator never decides pass or fail on
  a domain fact.