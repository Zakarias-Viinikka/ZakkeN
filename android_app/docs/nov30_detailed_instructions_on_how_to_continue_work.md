# Cross-client Android E2E: how to continue

> Superseded in part. Since this was written the debug command bus landed
> with a step runner (`E2E_ACTION_SYSTEM.md`), contract is 2, and the editor
> tests fail on the fast-typing corruption (`../../../docs/typing_corruption.md`).
> The harness description below is still accurate; the test list is not.

Written 2026-12-01, same day the work was paused. This file is the resume
point. Read it, then `nov30android_plan.md` in this folder (the checklist),
then `nov30_handoff_current.md` in the repo root (the older, still-accurate
history of the app and the emulator).

Where this file and `nov30android_plan.md` disagree, this file is newer.

## What already works (do not rebuild it)

`e2e_android_tests/` now holds two test suites and one Rust orchestrator.

- `manual_tests/` is the OLD Appium suite, moved there by `git mv`. It still
  runs via `../run-ui-tests.sh`, which now cds into `manual_tests/` before
  running `pytest tests/`.
- `tester/` is the NEW suite. Web client via Playwright, Android via adb
  only, no Appium.
- `orchestrator/` is a copy of `complete_e2e/orchestrator`, extended for the
  emulator. `./local_cargo.sh run` (or `c r`) from `e2e_android_tests/` runs
  it. Pass extra pytest args after `--`, e.g.
  `./local_cargo.sh run -- -k test_003`.

### Orchestrator behaviour (all verified by runs)

1. Takes `/tmp/zakken_e2e_android.lock` (pid + /proc stale check).
2. Checks the emulator: `get-state` = `device`, `sys.boot_completed` = 1,
   `ro.product.cpu.abi` = `x86_64`. Fails with the exact boot command.
3. Refuses to run if something listens on 127.0.0.1:3000 or the host:port in
   `android_app/local.properties` `server_url_default`. Override with
   `E2E_ALLOW_DEV_SERVER=1`.
4. Builds `server_core` and `trunk build`s `web_interface`.
5. Runs `android_app/install_on_emulator.sh` unless
   `E2E_SKIP_ANDROID_INSTALL=1`, then `run-as z.zndroid true` to prove the
   app is debuggable.
6. Wipes the world db (`E2E_DB_PATH`, default `/tmp/zakken_e2e_world.sqlite`),
   starts the server on a free port with `zzport/zzpath`, adds
   `adb -s emulator-5554 reverse tcp:<port> tcp:<port>`.
7. Serves `web_interface/dist`, puts the emulator window on the left half.
8. Runs pytest with `WEB_APP_URL`, `SERVER_PORT`, `E2E_DB_PATH`,
   `E2E_ARTIFACTS_DIR`.
9. Afterward, always: removes the override file, removes the reverse rule,
   force-stops the app, kills the server.

### Tests that pass today

- `test_000_smoke.py` — orchestrator plumbing (web reachable, world db exists)
- `test_001_lifecycle.py` — fresh_start registers exactly one user, stop()
  removes the override, reverse and process. 9.08 s.
- `test_002_receive_seeded_pages.py` — web seeds three pages, fresh Android
  shows all three. 18.71 s.
- `test_003_push_to_connected_android.py` — Android already connected and
  empty, web seeds three pages, Android shows them.
- `test_004_wipe_reset_register.py` — wipe with Android stopped, reset,
  re-register, fresh Android, seed, all titles show. 003+004 took 37.28 s
  together.

### `tester/support/` — what exists and does what

- `timeouts.py` — `DEFAULT_SECS = 2.0`, `ms()`, `secs()`. Every wait uses
  this unless a call site documents otherwise beside itself.
- `seconds.py` — plain seconds-to-ms, not speed-multiplied.
- `speed.py` — per-module multiplier from `speed_config.json` (all new
  modules are 0.3).
- `db.py` — read-only sqlite on `E2E_DB_PATH`. `query`, `list_tables`,
  `wait_until_server_has_pages`.
- `client_db.py` — `read_titles(page)`, `read_client_state(page)`.
- `setup_page.py` — `bring_up_registered`. Retries the fill-then-click,
  because the app can still be reloading into /setup and the reload clears
  the field.
- `test_events.py` — `wipe_server`, `reset_everything`, `insert_three_pages`,
  `enter_lonewolf`.
- `popup.py` — web popup log helpers.
- `narrate.py` — `say`, `app_said`, `announce_result` (single-page version).
- `world.py` — `reset_world(web, android)` (stops Android FIRST, then wipes),
  `count_users`, `wait_until_exactly_one_user`, `seed_three_pages`,
  `fresh_world_with_three_pages`, `count_letters`,
  `wait_until_letters_settle`.
- `screen_layout.py` — moves the Chromium window to the right half via CDP.
- `android/adb.py` — THE ONLY DOOR TO ADB. Serial constant
  `emulator-5554`. Whitelist: `shell`, `exec-out`, `logcat`, `reverse`.
  Refuses anything starting with `-`. Also `run_as(script)` for the app's
  data dir.
- `android/logcat.py` — `clear`, `dump`, `popups`, `crash_lines`,
  `wait_for_override_line`, `sync_lines`.
- `android/app.py` — `AndroidApp`: `fresh_start`, `restart`, `stop`,
  `cmd(name, **args)`, `has`, `require`, `probe_capabilities`, plus thin
  wrappers over the command bus (`conn_state`, `edit`, `kv_get`, ...) and
  the two `pytest.xfail` hooks (`leave_lonewolf_via_reconcile`,
  `hold_write_lock`).
- `android/ui.py` — uiautomator dump + parse, `tap_text`,
  `tap_content_desc`, `wait_text`, `create_page`, `dismiss_system_dialogs`,
  `current_texts`, `login_text_field`.
- `android/artifacts.py` — screencap + ui dump + logcat into the artifacts
  dir when a test fails.

### Gotchas learned the hard way (do not re-learn them)

- `AndroidRuntime` is NOT a crash marker. Every JVM start logs
  `>>> START com.android.internal.os.RuntimeInit`. Only `FATAL EXCEPTION`,
  `panicked`, `UnsatisfiedLink`, `DB init failed` indicate a crash.
- `uiautomator dump /dev/tty` prints `UI hierchary dumped to: ...` BEFORE
  and AFTER the hierarchy on the same stream. Parse has to cut at the end of
  `</hierarchy>`, not just at the first `<`.
- `uiautomator` needs more than 2 s. Measured 1.1-1.9 s. One call site has
  a documented 5 s timeout (hang guard, not a wait). Everything else is 2 s.
- Chromium launched with `--start-maximized` cannot be moved by
  `Browser.setWindowBounds` — it reports `left: 0, width: fullscreen`.
  Launch without that flag. Use CDP, not wmctrl, for the browser.
- `/Menu` on the web client is reached from local state BEFORE the server's
  `registered_users` row commits. `world.reset_world` waits for that row
  (`wait_until_exactly_one_user`) instead of relying on the count.
- The app's startup path: it mints or reads `server_url`, logs
  `SyncCore: using server url override: <url>`, registers, then connects.
  `AndroidApp.fresh_start` waits for that logcat line and for a new row in
  `registered_users`, and fails if neither appears.
- Never wipe while a connected Android client is running — except in the
  test that tests exactly that. `world.reset_world` enforces the ordering.
- Every adb call goes through `android/adb.py`. Do not spawn `adb` anywhere
  else. `test_000` is supposed to grep for that; it is not written yet.

## What the app-side change was, and what it unblocked

The Kotlin tree did not compile before 2026-12-01: the Rust `pages` table
moved from `page_status` (BLOB) to `page_is_disabled` (TEXT). That is now
fixed — a separate change, done by the human's other AI, documented in
`android_app/docs/V6_page_is_disabled_fix.md`. Result: `schemaDriftCheck`,
`compileDebugKotlin` and `compileReleaseKotlin` all pass, and
`install_on_emulator.sh` now installs an APK that knows about
`ServerUrlOverride`.

Three things that document got wrong, worth remembering if you touch this
area again:

- The `page_is_disabled` ColumnDef has `defaultValue = ""` in live Rust, not
  `"false"`. An untouched page gets `"false"` from the insert helper.
- `Tests/MirrorVsYrsCheck.kt` also called `getActivePagesBlob`; the doc
  missed it.
- `Recovery.kt` needed nothing: `CreateNewPage` still takes `snapshotOfEdit`.

## Changes on 2026-11-30 that touch the Kotlin tree

Two fixes landed in the Kotlin copies of the executor, mirroring the Rust
ones. Both are in `executor/TableWrites.kt`, and both change a signature, so
a stale `./update.sh` output plus an old caller will not compile — run
`./update.sh` before building.

- `deleteEveryBlockRow(blockId)` became
  `deleteEveryBlockRow(blockId, pageId)`. Keying on the block id alone is
  wrong because a cross-page move reuses the id: remove it from page A, add
  it to page B, same id. If B's letter applies first, the delete for A then
  matches both rows and the block disappears from the page it was moved to.
  The two callers are `Operations.deleteBlockRequiresThreeDbActions` (passes
  `ctx.pagesUpdate.pageId`) and `ApplyLetter`'s `ReconcileOp.Delete` arm
  (passes `plan.pageId`).
- `insertBlockRow` now reads the page's own row and mirrors its
  `page_is_disabled` onto the block row it inserts, instead of always
  writing `"false"`. A remote edit that lands after a disable letter used to
  leave live rows among disabled ones, and `isPageDisabled` reads one row of
  the page at random.

Neither is covered by a test yet. The first needs a cross-page drag with the
two letters forced out of order; the second needs an edit landing on a page
that was disabled in the same session.

## What is left (do these in order)

### 1. `CONTRACT.md` and the command bus

`e2e_android_tests/CONTRACT.md` does not exist yet. The spec for it is in
this file's parent plan and in the reasoning below. Write it exactly as
specified:

- Transport: debug-only manifest receiver, action `z.zndroid.debug.E2E`,
  extras `cmd`, `req`, `args_b64` (base64 of a JSON object, or empty).
- The receiver ALWAYS answers, even for an unknown command, by writing
  `files/e2e_out/<req>.json` (write tmp, then rename) with either
  `{"ok":true,"data":{...}}` or `{"ok":false,"error":"<code>","detail":"..."}`.
- Codes: `unknown_cmd`, `bad_args`, `editor_not_open`, `not_ready`,
  `internal`.
- It logs one line: `E2E cmd=<name> req=<req> ok=<bool>`.
- Slow commands take `goAsync()` + a coroutine and write the file when
  finished.
- Existing receivers (`TestTransactionReceiver`,
  `TestNotificationReceiver`, `TestLonewolfReceiver`) stay.

Commands to specify:

    ping             -> {"contract":1,"commands":[names implemented]}
    conn_state       -> {"state": ConnState name}
    client_state     -> {"user_id","drift_version","server_url","page_count"}
    pages            -> {"pages":[{"page_id","title","disabled"}]} in nav order
    blocks {page_id} -> {"blocks":[{"block_id","text","is_title"}]} model order
    enter_lonewolf   -> {"state": new state}
    edit {block_id, ops:[{kind:"append",text} | {kind:"replace",from,to,text}], interval_ms}
                     -> {"applied": n}
    kv {op:"get"|"set", key, value}
    nice to have: editors, outbox

The app-side prerequisites to list for the human:

- the receiver itself
- a debug-source-set `E2eEditorRegistry` (register/unregister block id ->
  WebView from the editor composable), with a no-op stub in `src/release`
  like `ServerUrlOverride`, and `./gradlew :app:compileReleaseKotlin` must
  stay green
- `userEdit` / `userAppend` added to `src/editor.js` plus a rebuild of
  `cm_bridge.js`; those dispatch a normal CM6 transaction with no `fromRust`
  annotation and userEvent `input.type`, so the existing update listener
  sends the usual `changes` event up to Kotlin
- the manifest entry in `src/debug/AndroidManifest.xml`

Do NOT implement this in Kotlin — an AI that writes Kotlin for this repo
has to be a different one with its own instructions. Your job is to write
`CONTRACT.md` and keep the tester's side of it correct.

### 2. `support/android/bus.py` and the command wrappers

`support/android/app.py` already contains the bus client (`cmd`, the
reply-file poll, `require`, `probe_capabilities`). It currently returns
"no reply" because the receiver does not exist. When it does:

- confirm `cmd("ping")` returns a contract number,
- confirm every wrapper works (`conn_state`, `client_state`, `pages`,
  `blocks`, `edit`, `kv_get`, `kv_set`, `outbox_size`),
- if any command is missing, `require()` skips the test with a clear message
  and `E2E_STRICT_CAPS=1` turns that skip into a failure.

The tests below are already written to the contract and skip cleanly today.

### 3. Tests 005-011

`test_005_live_android_sees_a_wipe`, `test_006_state_dump_conformance`,
`test_007_enter_lonewolf`, `test_008_fresh_client_no_lonewolf`,
`test_009_popup_once`, `test_010_deferred_uses_missing_hooks`, `test_011_storm`.
The list of what each does is in `nov30_handoff_current.md` under "Tests"
and in the original plan. Two porting notes:

- test_007 is a port of `complete_e2e/tester/tests/test_007_drift/test_enter_lonewolf.py`,
  minus the offline-event variant (unwritten on web too).
- test_009 needs the real key names and popup text from the app source:
  `client_drift_version` and `should_i_drift_popup` in
  `app/src/main/java/z/zndroid/sync/owner_of_interacting_with_server/Login.kt`,
  and the popup text `out of sync with server` (or `out of sync with server: <reason>`).
  Do not guess them.

### 4. Docs

- `e2e_android_tests/README.md` — two suites, how to run each
- `e2e_android_tests/STORED_AI_CONTEXT.md` — this suite in the style of
  `complete_e2e/STORED_AI_CONTEXT.md`
- `e2e_android_tests/CONTRACT.md` — see step 1
- an update section in the root `nov30_handoff_current.md`
- the "E2E android alternative" section of the root `todo.md`
- fix the stale pointer to `nov30progress.md` in
  `android_app/docs/TESTING_ON_PC.md`
- record: measured timings, the 005 outcome, whatever failed, the manual
  recovery commands, and the note that a concurrent `complete_e2e` run
  shares the DB path

## Commands to run

    # boot (human's tested command, run in a shell)
    (/home/zakke/Android/Sdk/emulator/emulator -avd e2e_x86 -port 5554 -no-snapshot -gpu host \
       > "$HOME/.android/e2e_x86.log" 2>&1 </dev/null &) \
      && adb -s emulator-5554 wait-for-device \
      && until [ "$(adb -s emulator-5554 shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done \
      && adb -s emulator-5554 shell wm size 720x1600 \
      && adb -s emulator-5554 shell wm density 280 \
      && echo "Emulator ready"

    # the full run
    cd ~/ProgStuff/ZakkeN/e2e_android_tests && ./local_cargo.sh run

    # a slice
    cd ~/ProgStuff/ZakkeN/e2e_android_tests && ./local_cargo.sh run -- -k test_007

    # skip the gradle rebuild (the APK is already installed)
    E2E_SKIP_ANDROID_INSTALL=1 ./local_cargo.sh run

    # artifact screenshots / ui dumps / logcat
    ls artifacts/android_e2e_<timestamp>/<test name>/

    # manual recovery if a run dies halfway (keeps the app off the dev server)
    adb -s emulator-5554 shell run-as z.zndroid rm -f files/server_url_override
    adb -s emulator-5554 reverse --remove tcp:<the port from that run>
    adb -s emulator-5554 shell am force-stop z.zndroid

    # the old Appium suite still works
    cd ~/ProgStuff/ZakkeN/e2e_android_tests && ./run-ui-tests.sh

Hard rule, no exceptions: every adb command carries `-s emulator-5554`.
The human's wireless phone may be connected. Never run adb without `-s`,
never `connect`, `disconnect`, `kill-server`, `start-server`, `devices`,
`tcpip`, or `root`.

## The state of the world db during a run

`/tmp/zakken_e2e_world.sqlite`. Wiped at the start of every orchestrator
run. `E2E_DB_PATH` overrides it. A concurrent `complete_e2e` run can share
it if the human points both at the same file; by default they do not.

## What is known to be flaky / suspect

- `world.wait_until_letters_settle` waits for `quiet_secs` (0.6) of no
  letter-count change, with a budget of `quiet_secs + default_secs`. It
  passed the last runs but is the slowest settling point in the setup.
- `AndroidApp.fresh_start` asserts exactly one new `registered_users` row.
  If the app ever registers twice (a real bug per test_001), the message
  includes both rows.
- The app starts fast enough on this emulator that 2 s from `am start` to
  the override line is comfortable. If a future run fails there, the
  failure message now lists `SyncCore` / `MainApplication` / `SyncListener`
  lines from logcat so you can see what the app did instead of guessing.
