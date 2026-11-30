# Cross-client E2E (Android emulator <-> zakken_server <-> web): current handoff

Written 2026-11-30. This file is self-contained and supersedes `nov30progress.md` if that file exists. No app or harness code has been changed yet. Only docs were written.

## Mission

Run the cross-client E2E suite on a PC emulator for the first time, fix what breaks, and make the harness resilient. Web client: Playwright (like `complete_e2e/`). Android client: x86_64 emulator driven by Appium/adb. Server: the real `zakken_server`. The todo.md section "E2E android alternative" is the whole original handoff; there is no separate preplan file (checked git history, commit 9dd1fdbe).

## Ground rules from the human

- Files come through zapcli: ask for several files in ONE code block, `cat /abs/a /abs/b`. Absolute paths only. Always pass a path to `t` (a bare `t` once printed an unrelated project).
- File changes are zap chains. `append` and `overwrite` fail if the file is missing, `create` fails if it exists.
- Update docs without asking the human. Concise answers, no word vomit. Do not touch `e2e_android_tests/` unless the task is about it. Known bugs are test material, not fixes.
- HARD RULE: every adb command uses `-s emulator-5554`. The human's wireless phone (`192.168.0.118:40431`) may be attached. Never run adb without `-s`, never disconnect or target it.

## Run commands (correct ones)

Boot the emulator (human's tested command; run in a shell):

    (/home/zakke/Android/Sdk/emulator/emulator -avd e2e_x86 -port 5554 -no-snapshot -gpu host > "$HOME/.android/e2e_x86.log" 2>&1 </dev/null &) && adb -s emulator-5554 wait-for-device && until [ "$(adb -s emulator-5554 shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done && adb -s emulator-5554 shell wm size 720x1600 && adb -s emulator-5554 shell wm density 280 && echo "Emulator ready: GPU host, 720x1600, density 280"

- AVD `e2e_x86`, image `system-images;android-34;google_apis;x86_64` (google_apis, NOT Play Store, because Play images block `run-as`), Pixel 6, KVM works, animations disabled, emulator log at `~/.android/e2e_x86.log`.
- The GTX 1070 driver (550.163) is below the emulator's Vulkan requirement (553.35), so rendering may fall back to software. Expect slow UI, so Android waits need named timeouts above the 2 s default.

Build and install on the emulator (from `android_app/`; a physical phone wins unless ANDROID_SERIAL is set):

    ANDROID_SERIAL=emulator-5554 ./build_and_install.sh

Check the app on the emulator:

    adb -s emulator-5554 shell getprop ro.product.cpu.abi          # x86_64 (confirmed)
    adb -s emulator-5554 shell pidof z.zndroid                     # non-empty if the app process is alive
    adb -s emulator-5554 logcat -d | grep -E "z.zndroid|AndroidRuntime|UnsatisfiedLink"

Planned test run (from `complete_e2e/`, where `c r` runs the orchestrator; it forwards argv and the environment to pytest, so no Rust change is needed):

    ANDROID_SERIAL=emulator-5554 c r -- -k android

`run-ui-tests.sh` in `e2e_android_tests/` refuses emulators in three places and demands exactly one device. Do not use it for the emulator.

## Verification state of the app on the emulator

- ABI confirmed x86_64. The human says the app appears to run.
- `adb -s emulator-5554 logcat -d -s MainApplication:V SyncCore:V AndroidRuntime:E` printed NOTHING. That means no crash and no "DB init failed" line, but it is not proof the app ran: `SyncCore` should log "minted server_url" on a true first launch, and an empty result may only mean the app was not launched since the logcat buffer was last filled. Run the three check commands above after launching the app on the emulator to settle it. If `UnsatisfiedLinkError` shows up, fix the x86_64 libs first.

## How complete_e2e works (details in `complete_e2e/STORED_AI_CONTEXT.md`)

- Rust `orchestrator/` builds the server and web app, picks two free ports, wipes `/tmp/zakken_e2e_world.sqlite` (+ -wal/-shm), spawns the server with `zzport <port> zzpath <db>`, serves `web_interface/dist`, runs `python3 -m pytest -v <argv>` in `tester/` with env `WEB_APP_URL` and `SERVER_PORT`, kills the server, exits with pytest's code. It hard-codes the `tester/` folder.
- ONE server per orchestrator run, shared by all tests. Tests reset the world with window events (`wipe_server`, `reset_everything`, `insert_three_pages`), never by restarting the server.
- Fixtures: `playwright_instance`, `browser`, `page`, `web_app` (session-scoped), `two_browser_stage` (closes the shared `page`). Per-module speed multiplier in `tester/speed_config.json` (keys are test module or function names). Timeouts: `support/timeouts.py`, DEFAULT_SECS 2.0, `ms()` / `secs()`. `how_to_write_tests.md`: no padded waits; a longer wait gets a named constant beside the call site.
- Web events: `wipe_server`, `reset_everything`, `insert_three_pages`, `enter_lonewolf`, `read_titles` (-> `window.__read_titles__`), `read_client_state`, `read_conn_state`, `show_popup`. Popup log `window.__popup_log__`, `assert_no_error_popups`.
- `bring_up_registered(page, port, prefix)` lands a page at /Menu from /custom_port_setting_page, /setup or /Menu.
- `fresh_world_with_three_pages(stage)` needs the two-browser stage, so it is not reusable as is. Write an Android-friendly variant: one web page, wipe server, `reset_everything` + `bring_up_registered`, `insert_three_pages`, `wait_until_server_has_pages(3)`.
- Server-side checks read the sqlite file directly (`support/db.py`: `query`, `wait_until_server_has_pages`). Tables: `registered_users`, `pages`, `love_letters_from_clients`. Seed titles: "Grocery list", "Work notes", "Ideas".
- Server crate: `zakken_server/server_side/server_core/src` has `main.rs`, `setup.rs`, `socket.rs`, `allowed_requests/*`, `telephone/`. The bind address is not read yet (probably `socket.rs` or `setup.rs`). `adb reverse` makes it irrelevant for the plan, but read it before assuming 127.0.0.1 or 0.0.0.0.

## Android app facts that matter

- `Core.kt::connectToSocket` runs from `MainApplication.onCreate`. It reads `key_value_storage.server_url`, else mints `BuildConfig.SERVER_URL_DEFAULT` (from `android_app/local.properties` `server_url_default`, currently `ws://192.168.0.177:3000/ws`, the dev PC's LAN IP), else `ws://127.0.0.1:3000/ws`. After `pm clear` the app therefore dials the LAN IP on port 3000, not the test server's random port. A broadcast after launch loses the race with `connectToSocket`.
- Debug manifest has `usesCleartextTraffic="true"` (`ws://` works). Debug receivers: `BEGIN_TEST_TX`, `END_TEST_TX_ROLLBACK`, `CHECK_SYNC`, `NOTIFY_TEST_DONE`. The old external-transaction approach suits a persistent local DB; with a shared wiped server use `adb -s emulator-5554 shell pm clear z.zndroid` per test.
- Wiping the server bumps the drift version. A running Android client that sees it goes Lonewolf ("out of sync with server" error popup). So: wipe the server, THEN `pm clear` and launch.
- UI: nav rows are plain text, "+ New Page" button, eye button content-desc `Hide <title>`. Blocks are CM6 editors in WebViews since 2026-11-25, so block text is probably not in the accessibility tree and `flows.add_body_block` (looks for `android.widget.EditText`) is probably stale. Assert nav titles via Appium and block content via the DB. Android DB is `my_database.db` (path under `/data/data/z.zndroid/databases/` unconfirmed; copy with `run-as`, include -wal; a host `sqlite3` is unconfirmed).
- The existing harness fails any step during which a `GlobalPopup` logcat line appears, including info popups. `ui.DEFAULT_TIMEOUT` is 3 s. AI shells need the nvm node paths for `appium` (see `run-ui-tests.sh`).
- Sync status (docs 2026-11-15): receive path verified on a phone. Send path, two-client visibility, drift/reconcile and wipe are NOT verified on Android. Expect real bugs.

## Decision 1: fork vs flag. Recommended: IN-TREE, OPT-IN (human has not answered)

- `complete_e2e/tester/support/` and `e2e_android_tests/support/` are both top-level packages named `support`, each with a `conftest.py`, so importing both cannot work.
- A fork copies six orchestrator files plus fresh_world, db, popup, narrate and speed helpers. In-tree needs no Rust change.
- Plan inside `complete_e2e/tester/`: `tests/test_008_android/`; `support/android/` (namespaced subpackage with a small copy of the Appium/adb pieces: driver, ui primitives, logcat, adb helpers; do NOT import `e2e_android_tests/support`); Android fixtures skip when `ANDROID_SERIAL` is unset and import Appium lazily, so a plain `c r` is unchanged. The `.venv` needs `Appium-Python-Client`. The fixture starts and stops the Appium server. Android waits use named constants; add a `speed_config.json` entry per module.

## Decision 2: debug-only server URL override. Recommended (human has not answered)

- `serverUrlOverride(): String?` defined in `android_app/app/src/debug/java/z/zndroid/` (reads `files/server_url_override` in the app data dir) and in a NEW `src/release/` source set (returns null). One line in `Core.kt`: `val url = serverUrlOverride() ?: stored ?: mintServerUrl()`. Never persist it. No `if (BuildConfig.DEBUG)` guard in `src/main`, because the reading code would still ship in release.
- Harness: `adb -s emulator-5554 shell run-as z.zndroid mkdir -p files` then write `ws://127.0.0.1:<SERVER_PORT>/ws` into the file, plus `adb -s emulator-5554 reverse tcp:<SERVER_PORT> tcp:<SERVER_PORT>`. Same port on both sides keeps parallel runs possible.
- Risks: (1) silent fallback to the real dev server at 192.168.0.177 if the override fails. The harness must verify a NEW row in the e2e db `registered_users` right after launch and abort otherwise. (2) `run-as` on a cleared app (`files/` missing; unverified). (3) Teardown must delete the override and run `adb -s emulator-5554 reverse --remove tcp:<SERVER_PORT>`. (4) The release stub is untested; run `./gradlew :app:compileReleaseKotlin` once, because `build_and_install.sh` builds debug only.
- Rejected: writing `server_url` into the DB after launch (race); pinning the server to 3000 with `ws://10.0.2.2:3000/ws` (breaks parallel runs, needs a 0.0.0.0 bind); editing `local.properties` (also changes the phone build).

## Test #1 (agreed shape)

Web writes first, Android launches after (exercises the receive path, the one verified path).
1. World: wipe server, one web client registers, `insert_three_pages`, `wait_until_server_has_pages(3)`.
2. Android: `pm clear`, `adb reverse`, write the override, launch.
3. Assert: a new `registered_users` row; the three titles appear in the Android nav within a bounded wait (Appium text); no lonewolf banner; no `GlobalPopup` logcat lines.
4. Optional: block content via a DB pull.
Test #2 (reverse direction: Android connected and empty, web pushes pages) targets the known "start over fresh" bug in todo.md.

## Next steps

1. Human answers yes/no on Decision 1 and Decision 2.
2. Settle app-on-emulator verification with the check commands above.
3. Implement the override (debug + release source sets, one line in `Core.kt`); compile release once.
4. Build `support/android/`, fixtures, Test #1; run it; fix what breaks; add resilience (readiness waits, teardown that always removes the override and `adb reverse` and force-stops the app, clear failure messages).

## Update: emulator app check (2026-11-30, later)

- `pidof z.zndroid` returned nothing and logcat held no app lines. The app was installed but never launched on the emulator. The earlier empty `MainApplication/SyncCore/AndroidRuntime` result was therefore meaningless. The "app appears to run" claim is still unverified.
- Launch command: `adb -s emulator-5554 shell am start -n z.zndroid/.MainActivity`. Then check `pidof` and grep logcat for `MainApplication|SyncCore|SyncLogin|AndroidRuntime|UnsatisfiedLink|FATAL`.
- Warning: until the URL override exists, a launch dials `192.168.0.177:3000` (the dev PC). If the dev server runs there, the emulator registers a user on it. Stop it before launching.
- Decisions 1 and 2 are still unanswered by the human.

## Update: emulator verified, override implemented (2026-11-30, later)

- Emulator app check PASSED: process alive, no FATAL or UnsatisfiedLinkError, x86_64 libs load. The dev server log showed a client from 192.168.0.177 (the PC, NAT for the emulator) doing register, login, get-all-pages and get-unsent-letters. Sync connect and login work on the emulator.
- Server bind address: `0.0.0.0:3000` by default (server_core). The orchestrator overrides the port with `zzport`.
- Side effect: the emulator registered a user (12d005f4-7c60-4559-8058-879c71b978fc) on the real dev server, because without an override the app dials `BuildConfig.SERVER_URL_DEFAULT` (LAN IP, port 3000). Risk #1 was real.
- Decision 2 implemented (human applied the chain):
  - `android_app/app/src/debug/java/z/zndroid/sync/owner_of_interacting_with_server/ServerUrlOverride.kt` reads `/data/data/z.zndroid/files/server_url_override`. It returns null if the file is absent, THROWS if the file exists but does not start with `ws://`, and logs `SyncCore: using server url override: <url>` on success. The harness should wait for that logcat line.
  - `android_app/app/src/release/java/.../ServerUrlOverride.kt` is the stub that returns null.
  - `Core.kt`: `val url = serverUrlOverride() ?: stored ?: mintServerUrl()`. The override is never persisted.
- Still to verify: `./gradlew :app:compileReleaseKotlin :app:compileDebugKotlin` (release stub untested), and that `run-as z.zndroid` can write `files/server_url_override` after `pm clear` (needs `mkdir -p files`; unverified).
- Harness recipe per test: wipe server via web, then `pm clear`, `run-as ... mkdir -p files`, write `ws://127.0.0.1:<SERVER_PORT>/ws`, `adb -s emulator-5554 reverse tcp:<SERVER_PORT> tcp:<SERVER_PORT>`, launch, wait for the `using server url override` log line, confirm a NEW `registered_users` row in `/tmp/zakken_e2e_world.sqlite`. Teardown: delete the override file, `reverse --remove`, force-stop.
- Decision 1 (in-tree, opt-in, `tests/test_008_android/` + `support/android/`) is still unanswered by the human; proceed with it unless told otherwise.
