# Where the e2e tests are

The Android end-to-end tests do not live in `android_app`. They are in the
sibling repo folder `android_e2e/` (same parent as `android_app`).

- `android_e2e/tester/` — the live suite. Pytest tests in `tester/tests/`,
  helpers in `tester/support/`. Android is driven over the debug broadcast
  bus, no Appium. Start with `tester/tests/test_004_markers.py` for markers
  and `test_003_typing.py` for typing.
- `android_e2e/manual_tests/` — the old Appium suite. Kept for reference,
  do not add to it.
- `android_e2e/artifacts/` — past runs, each with `logcat.txt`.
- `android_e2e/README.md` — how to run the orchestrator.

## Running

    cd ~/ProgStuff/ZakkeN/android_e2e
    ./local_cargo.sh run                    # everything
    ./local_cargo.sh run -- -k test_008     # one test
    E2E_SKIP_ANDROID_INSTALL=1 ./local_cargo.sh run   # reuse the installed APK

The orchestrator builds the server, web app and debug APK, runs pytest, and
tears down.

## The tester cannot touch the screen

`tester/tests/test_000_smoke.py::test_hard_rules_static_analysis` rejects any
tester file that mentions `input tap`, `input swipe`, `dumpsys`, `screencap`,
`exec-out` or `support.android.ui`. `uiautomator dump` is allowed only in the
one approved place (`tester/APPROVED_SCREEN_READS.md`). So a test that needs a
touch gesture has to go through a debug-bus command implemented on the app
side, not through adb input.

## The app side of the bus

All under `android_app/app/src/debug/java/z/zndroid/`:

- `E2eReceiver.kt` — the broadcast receiver; `COMMANDS` is the list of
  one-shot commands, `LONG_COMMANDS` the ones that answer asynchronously.
- `E2eActionRunner.kt` — the implementations of `run_steps`, `place_marker`,
  `marker_state`, `focus_block`, etc.
- `E2eNavBridge.kt` — what `MainActivity` hands the receiver so it can
  navigate (`open_page`, `go_back`, `nav_state`).
- `E2eEditorRegistry.kt` — block id to WebView, plus event counters.

The Python client is `android_e2e/tester/support/android/app.py`. The design
doc is `android_app/docs/E2E_ACTION_SYSTEM.md`.
