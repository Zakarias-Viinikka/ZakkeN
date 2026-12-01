# Android cross-client E2E: plan and checklist

Written 2026-12-01. This is the working plan for the second cross-client suite.
`nov30_handoff_current.md` holds the history and the app facts; this file holds the
todo list and is ticked as the work lands. Where the two disagree, this file wins.

Scope was extended by the human after the handoff: the tester is a NEW package
inside `e2e_android_tests/` (not in-tree under `complete_e2e/tester/`), the old
Appium suite moves to `manual_tests/`, Android is driven by adb only through one
choke point, and the app talks back over a single debug broadcast "command bus"
described in `e2e_android_tests/CONTRACT.md`. Handoff Decision 1 (in-tree,
opt-in) is therefore dead; Decision 2 (URL override) is implemented and stays.

> Written 2026-11-30, before the debug command bus existed. Where this file
> and `nov30_detailed_instructions_on_how_to_continue_work.md` disagree, the
> latter is newer. The editor tests named here now fail on a different bug;
> see `../../../docs/typing_corruption.md`.

## Ground rules to obey at all times

- Every adb call carries `-s emulator-5554`. The human's wireless phone may be
  attached. Never run adb without `-s`, never connect/disconnect/kill-server/
  start-server/devices/tcpip/root.
- One choke point for adb (`tester/support/android/adb.py`, plus one small Rust
  module in the orchestrator). The serial is a constant, never read from env.
  Whitelisted subcommands only. `test_000` greps the tester source and fails if
  anything else spawns adb.
- Do not touch `complete_e2e/` or phone-app code. No Kotlin from me. Docs-only
  edits under `android_app/docs/` are allowed.
- No padded waits. Every wait has a named constant beside its call site with a
  one-line comment naming the measured number.
- Known bugs are test material. Do not fix them.

## Checklist

### 0. Repo move
- [x] `git mv tests conftest.py support manual_tests/` inside `e2e_android_tests/`
- [x] `run-ui-tests.sh` runs `pytest tests/` from `manual_tests/`, still refuses emulators
- [x] `requirements.txt`: add `playwright`, `pytest` (one shared `.venv`)
- [x] Checkpoint: `pytest --collect-only` from `manual_tests/` -> 3 tests collected

### 1. Orchestrator + web-only tester
- [x] Copy `complete_e2e/orchestrator` into `e2e_android_tests/orchestrator`, sibling paths kept
- [x] Add lockfile `/tmp/zakken_e2e_android.lock` (pid, /proc stale check, removed on exit)
- [x] Emulator preflight: `get-state`=device, `sys.boot_completed`=1, `ro.product.cpu.abi`=x86_64, fail with the boot command
- [x] Dev-server tripwire on 127.0.0.1:3000 and `server_url_default`, unless `E2E_ALLOW_DEV_SERVER=1`
- [x] Install step via `android_app/install_on_emulator.sh` unless `E2E_SKIP_ANDROID_INSTALL=1`, then `run-as z.zndroid true`
- [x] DB path from `E2E_DB_PATH` (default `/tmp/zakken_e2e_world.sqlite`), wipe +wal +shm, pass to server and pytest
- [x] Pytest env: WEB_APP_URL, SERVER_PORT, E2E_DB_PATH, E2E_ARTIFACTS_DIR, HEADLESS, argv
- [x] Safety net after pytest: rm override, `reverse --remove`, force-stop, kill server, exit with pytest code
- [x] Tester skeleton: conftest, support/{timeouts,speed,db}, trivial test
- [x] `speed_config.json` entries per new module (0.3)
- [ ] Checkpoint: `c r` passes on the trivial test (blocked: emulator not running; orchestrator compiles, preflight fails as designed)
- [ ] `support/{narrate,popup,client_db,read_conn_state,setup_page,test_events}` copied once step 3 needs them

### 2. adb choke point + lifecycle + test 001
- [x] `support/android/adb.py`: `shell`, `exec_out`, `run_as`; whitelist; rejects caller `-s`
- [x] `support/android/logcat.py`: `logcat -c`, `logcat -G 16M`, override-line wait, crash scan
- [x] `support/android/app.py` lifecycle: `fresh_start`, `restart`, `stop`, teardown fixture
- [x] `world.reset_world(web, android)`: android.stop() first, then wipe
- [x] One-time session capability probe (ping), have/missing table
- [x] test_001 lifecycle
- [x] Checkpoint: passes in 9.08 s wall clock from `local_cargo.sh run -- -k test_001`
- [x] `world.wait_until_exactly_one_user()`: `/Menu` arrives before the register row commits, so the count was racing the counter
- [x] `logcat.sync_lines()`: a failed override wait now shows what the app logged instead

Note: `install_on_emulator.sh` now needs the V6 schema fix to have landed;
before that the installed APK predated `ServerUrlOverride` and minted the
dev-server URL. Confirmed by `lastUpdateTime` in `dumpsys package`.

### 3. UI + tests 002-004
- [x] `support/android/ui.py`: `uiautomator dump` with retries, ElementTree, tap by text/desc, `create_page`, `dismiss_system_dialogs`
- [x] `support/android/artifacts.py` on failure: screencap, ui dump, logcat
- [x] test_002 receive seeded pages (18.71 s)
- [x] test_003 push to connected Android ("start over fresh")
- [x] test_004 wipe/reset/register flow
- [x] Checkpoint: 003 and 004 pass, 37.28 s for the pair

Findings worth knowing:

- test_003 (push to a connected, empty Android client) PASSES, so the "start
  over fresh" gap the handoff expected to expose did not reproduce here. The
  client picked up all three pages created after it connected. Either the bug
  was fixed since todo.md was written, or it only shows on a path this test
  does not take (e.g. a client that was NOT empty when it connected).
- `AndroidRuntime` must not be a crash marker: every JVM start logs
  `>>> START com.android.internal.os.RuntimeInit`, so matching it made healthy
  launches look like crashes.
- `uiautomator dump /dev/tty` prints a "UI hierchary dumped to" line before AND
  after the hierarchy. Parsing has to cut at `</hierarchy>`, not just at `<`.
- A maximized Chromium window ignores `Browser.setWindowBounds` position; it
  reports left=0 width=fullscreen. Launch without `--start-maximized`.
- `uiautomator` needs more than 2 s: measured 1.1-1.9 s, and 2 s cut it off, so
  that one call site has a documented 5 s timeout. It is a hang guard, not a
  wait.

### 4. Command bus + CONTRACT + tests 005-011
- [x] The command bus, but not as planned here: there is no `CONTRACT.md`
  and no `support/android/bus.py`. The receiver lives in
  `app/src/debug/java/z/zndroid/E2eReceiver.kt`, its contract is the
  `ping` reply, and the client wrappers are in
  `support/android/app.py`. Reference:
  `android_app/docs/E2E_ACTION_SYSTEM.md` and the "E2E command bus" section
  of `AI_READ_THIS.md`.
- [x] `app.py` command wrappers + `require()` with `pytest.skip` (strict
  mode env `E2E_STRICT_CAPS=1`)
- [x] test_000 hard rules + capability report
- [x] test_006 state-dump conformance (`tester/tests/test_006_command_bus.py`,
  passes)
- [x] An action system the plan did not anticipate: `run_steps` runs a whole
  script of editor actions in one broadcast, because per-broadcast latency
  cannot put two edits inside one 500 ms batcher window. It carries
  `await_page_ready`, `await_block_text` and `editor_state` too.
- [ ] test_007 enter_lonewolf (#2) — the number now belongs to the typing
  test; enter_lonewolf is covered by `android.enter_lonewolf()` in the bus
  but has no test of its own.
- [ ] test_008 fresh client no lonewolf (#11)
- [ ] test_009 popup once (#10)
- [ ] test_010 deferred #4/#5/#6/#7 (xfail at the missing hook), #8 xfail(strict=False)
- [ ] test_011 storm
- [ ] Confirm every bus test collects and skips with a clear reason
- [ ] Stop and tell the human what to implement in Kotlin

### 5. Docs
- [ ] `README.md`: two suites, how to run each
- [ ] `STORED_AI_CONTEXT.md` for the new suite
- [ ] `CONTRACT.md`
- [ ] Update section in `nov30_handoff_current.md`
- [ ] `todo.md` "E2E android alternative" section
- [ ] Fix stale `nov30progress.md` pointer in `android_app/docs/TESTING_ON_PC.md`
- [ ] Record: measured timings, 005 result, failures, manual recovery commands, shared DB path warning

## Notes carried over

- The debug app already has a partial lonewolf hook I added earlier:
  `TestLonewolfReceiver` (src/debug), actions `z.zndroid.debug.ENTER_LONEWOLF` and
  `z.zndroid.debug.READ_CONN_STATE`, logcat only, no reply file. The E2E bus's
  `enter_lonewolf` / `conn_state` supersede it. The bus receiver should reuse the
  same state mapping (Connected/LoggingIn/Lonewolf -> Lonewolf, else
  LonewolfAndOffline) and should NOT bump the drift version.
- `enterLonewolf()` in `Login.kt` shows a popup; the harness fails on any
  GlobalPopup line, so the bus command must not call it.
- The tree does not compile today (`ApplyLetter.kt`, `Bootstrap.kt`,
  `PageActions.kt`, `Operations.kt` fail against the V5->V6 schema change, and the
  schema drift detector aborts preBuild). Until that is fixed
  `install_on_emulator.sh` cannot produce an installable APK, so steps 1-3 can
  only be validated up to the build step.
