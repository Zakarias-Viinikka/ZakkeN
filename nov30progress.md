# nov30progress: cross-client E2E (Android emulator <-> zakken_server <-> web)

Written 2026-11-30 by an AI session that read code and docs only. NOTHING has been built, run or changed on disk yet. Fresh AI: read this first, then continue at "Next steps".

## Mission

Run the cross-client E2E suite on a PC emulator for the first time, fix whatever breaks, and make the harness resilient. Web client = Playwright (like `complete_e2e/`). Android client = x86_64 emulator driven by Appium/adb (like `e2e_android_tests/`). Server = the real `zakken_server`.

The todo.md section "E2E android alternative - preplan handed off" has no separate preplan file behind it (checked git history, commit 9dd1fdbe). That section is the whole handoff.

## Ground rules from the human

- Files come through zapcli. Ask for several files in ONE code block: `cat /abs/a /abs/b`. Absolute paths only.
- The human's cwd moves. A bare `t` printed the wrong project once (`/home/zakke/ProgStuff/egui/ai_harness`). Always pass a path: `t /home/zakke/ProgStuff/ZakkeN/complete_e2e`.
- File changes are zap chains (replace/overwrite/create with @old/@new/@end).
- Concise, action-focused. Ask before running anything. Do not edit `e2e_android_tests/` unless the task is about that harness.
- Tests that are wrong get reported to the human. Known bugs are test material, not fixes (todo.md audit list).

## Environment facts (checked 2026-11-30)

- SDK: `/home/zakke/Android/Sdk` has build-tools, emulator, platform-tools, platforms, licenses, sources. It does NOT have `cmdline-tools` (no sdkmanager/avdmanager) and does NOT have `system-images`. `~/.android/avd` is empty. So there is no emulator image and no AVD. The "emulator ABI support is ready" claim in todo.md means the x86_64 `.so` files exist in `jniLibs/x86_64/`. They have never run on an emulator.
- `emulator` is not on PATH. The binary is `/home/zakke/Android/Sdk/emulator/emulator`.
- KVM: `/dev/kvm` exists (group kvm) and the user is in group kvm.
- Only device attached: the physical phone, wireless adb `192.168.0.118:40431`. Running the existing `build_and_install.sh` just now installed on the phone (it prefers physical devices).
- Plan for the image: API 34 `google_apis` `x86_64` (minSdk is 31; NOT a Play Store image, those block `run-as`). Needs cmdline-tools first (zip or Android Studio SDK Manager).
- With phone and emulator both attached, scripts must pass `ANDROID_SERIAL=emulator-5554` (`build_and_install.sh` honors it) and `DEVICE_SERIAL=emulator-5554` for the Appium driver. `run-ui-tests.sh` demands exactly one device and refuses emulators in three places (`dev_ready`, the `SERIAL` pick, and the `emulator-*` exit 4). Do not reuse it for the emulator.

## How complete_e2e works (read STORED_AI_CONTEXT.md there for detail)

- Rust `orchestrator/` builds the server and web app, picks two free ports, wipes `/tmp/zakken_e2e_world.sqlite` (+ -wal/-shm), spawns the server with `zzport <port> zzpath <db>`, serves `web_interface/dist` over axum, then runs `python3 -m pytest -v <argv>` in `tester/` with env `WEB_APP_URL` and `SERVER_PORT`. Kills the server after, exits with pytest's code. `c r -- -k name` forwards args. It runs from `complete_e2e/` (`local_cargo.sh` prepends `.venv/bin`; do not `source activate`).
- ONE server per orchestrator run, shared by all tests. Tests reset the world with window events (`wipe_server`, `reset_everything`, `insert_three_pages`), not by restarting the server. (An earlier proposal in this session assumed a fresh server per test. That was wrong.)
- The server's bind address is unknown (orchestrator only checks 127.0.0.1). Read `zakken_server/server_side/server_core/src/main.rs` before relying on 10.0.2.2.
- Tester fixtures: `playwright_instance` (session), `browser`, `page`, `web_app`, `two_browser_stage` (two Chromium windows "Brave"/"Edge", closes the shared `page` first), per-test speed multiplier from `tester/speed_config.json`. Timeouts come from `support/timeouts.py` (`DEFAULT_SECS = 2.0`). Do not pad waits (`how_to_write_tests.md`).
- Helpers worth reusing: `support/fresh_world.py::fresh_world_with_three_pages(stage)` (needs the two-browser stage), `support/db.py` (`query`, `wait_until_server_has_pages`), `support/client_db.py::read_titles`, `support/test_events.py`, `support/read_conn_state.py`, `support/popup.py`, `support/narrate.py`. Server-side checks read the sqlite file directly; tables include `pages`, `registered_users`, `love_letters_from_clients`.
- Seed titles from `insert_three_pages`: "Grocery list", "Work notes", "Ideas".
- Orchestrator hard-codes the tester folder (`tester/` next to the orchestrator crate), so a second suite needs a small orchestrator change or its own orchestrator.

## Android app facts that matter for the harness

- Server URL: `Core.kt::connectToSocket` runs from `MainApplication.onCreate`. It reads `key_value_storage.server_url`, and on first run mints `BuildConfig.SERVER_URL_DEFAULT` (from `android_app/local.properties` `server_url_default`, currently `ws://192.168.0.177:3000/ws`, the dev PC's LAN IP) or `ws://127.0.0.1:3000/ws` if empty. After `pm clear` the app would dial that LAN IP on port 3000, NOT the test server's random port.
- A broadcast sent after launch loses the race against `connectToSocket` (it starts in `onCreate`).
- Chosen direction (needs human OK): a DEBUG-only override read by `connectToSocket` before it connects, e.g. a file in the app's files dir (`server_url_override`) written by the harness with `adb shell run-as z.zndroid ...` before launch. Combine with `adb reverse tcp:3000 tcp:<SERVER_PORT>` and the override `ws://127.0.0.1:3000/ws`, so it works whatever the server binds to and whatever the LAN IP is. Alternatives: pin the server to 3000 and bind 0.0.0.0 with url `ws://10.0.2.2:3000/ws` (no app change, breaks parallel runs); change local.properties (changes the phone build too).
- Debug manifest already has `usesCleartextTraffic="true"`; `ws://` works. Debug receivers exist: `BEGIN_TEST_TX`, `END_TEST_TX_ROLLBACK`, `CHECK_SYNC`, `NOTIFY_TEST_DONE`.
- The existing Android harness opens one external DB transaction for a whole run (`BEGIN_TEST_TX`). That suits a persistent local DB. With a shared wiped server, plan on `adb shell pm clear z.zndroid` per test instead.
- Wiping the server bumps the drift version. A client that stays alive through a wipe goes Lonewolf ("out of sync with server" error popup). So the order for a clean Android is: wipe server, THEN `pm clear` and launch the app. A cleared app mints a new user id, registers, and stores the server's drift version.
- UI: nav rows are plain text (title rows, "+ New Page" button, eye button content-desc `Hide <title>`). Each block is a CM6 editor in a WebView since 2026-11-25, so block text is probably NOT in the accessibility tree. `flows.add_body_block` looks for `android.widget.EditText` and is probably stale. Prefer nav-title assertions through Appium and DB assertions for block content. Android DB is `my_database.db` (full path under `/data/data/z.zndroid/databases/` unconfirmed; copy it with `run-as`, include the -wal file; a host `sqlite3` binary is unconfirmed).
- The harness fails any step during which a `GlobalPopup` logcat line appears, including informational popups.
- `e2e_android_tests` details: `ui.DEFAULT_TIMEOUT` is 3 s; `pytest.ini` has `-x`; Appium session is session-scoped with `noReset`; `driver.py` reads `DEVICE_SERIAL`, `APPIUM_URL`, `APP_PACKAGE`; AI shells need nvm paths for `appium` (see `run-ui-tests.sh`).
- Sync status (docs, 2026-11-15): receive path verified on a real phone. Send path, two-client visibility, drift/reconcile and wipe are NOT verified on Android. Expect real bugs there.

## Proposed design (partly confirmed)

1. Fork vs flag: recommended a new `complete_e2e_android/` that imports `complete_e2e/tester/support` (web helpers) by sys.path and `e2e_android_tests/support` (Appium/ui/flows), and adds its own `tester/support/android.py`. Needs one small orchestrator change (an env var or arg to choose the tester folder) or a copy of the orchestrator. The human has NOT answered this yet. Ask.
2. Driver coexistence: one pytest process, one thread, sequential steps. Playwright sync API and Appium are both blocking; neither needs an event loop. Threads only for a storm test, deferred.
3. Per-test Android lifecycle: wipe/reset world via web events, `adb reverse`, write the URL override, `pm clear`, launch, assert, force-stop and `adb reverse --remove` on teardown. Appium session itself session-scoped.

## Test #1 (agreed shape, simplified)

Web writes first, Android launches after (exercises the receive path, the one verified path).

1. World: wipe server, one web client registers (single `web_app` fixture is enough; the Android client replaces Edge), `insert_three_pages`, `wait_until_server_has_pages(3)`.
2. Android: `pm clear`, install override and reverse, launch.
3. Assert (nav titles via Appium, no WebView needed): "Grocery list", "Work notes", "Ideas" appear in the nav within a bounded wait; no lonewolf banner; no GlobalPopup lines in logcat.
4. Optional second assert: block content via DB pull.

Test #2 candidate (reverse direction): Android connected and empty, then web pushes pages. Hits the known "start over fresh" problem noted in todo.md; good for proving the harness catches real bugs.

## Next steps

1. Get an emulator: install cmdline-tools, `sdkmanager "system-images;android-34;google_apis;x86_64"`, `avdmanager create avd`, boot with `/home/zakke/Android/Sdk/emulator/emulator -avd <name>`. Confirm `adb devices` shows `emulator-5554`.
2. Smoke test the x86_64 libs: `ANDROID_SERIAL=emulator-5554 ./build_and_install.sh`, open the app on the emulator. `TESTING_ON_PC.md` says "done" means settings, nav and opening a page all work. This has never been tried; native lib load failures (`MainApplication.onCreate`) are the first likely breakage.
3. Ask the human: fork vs flag (above), and OK for the debug-only URL override in `src/debug`/`Core.kt`.
4. Read before coding: `zakken_server/server_side/server_core/src/main.rs` (bind address), `complete_e2e/tester/support/{setup_page,test_events,popup,client_db,read_conn_state,speed,timeouts}.py`, `tester/speed_config.json`, `e2e_android_tests/support/logcat.py`, `android_app/app/src/main/java/z/zndroid/Storage/StorageAccess.kt`.
5. Build the Android support module, then Test #1, run it, fix what breaks, then add resilience (readiness waits, teardown that always removes `adb reverse` and force-stops the app, clear failure messages).

## UPDATE (later 2026-11-30): emulator done, decisions recommended. Supersedes earlier sections where they conflict

### Emulator: DONE
- AVD `e2e_x86`, image `system-images;android-34;google_apis;x86_64`, Pixel 6 profile, serial `emulator-5554`. KVM works. Animations disabled. The AVD creation printed a harmless missing `devices.xml` warning.
- Host GPU: the GTX 1070 driver (550.163) is below the emulator's Vulkan requirement (553.35), so graphics may fall back to software rendering. CPU is still KVM-accelerated. Expect slow UI frames, so Android waits need longer named timeouts than the 2 s default.
- Boot command (human's, tested), run it in a shell:

  (/home/zakke/Android/Sdk/emulator/emulator -avd e2e_x86 -port 5554 -no-snapshot -gpu host > "$HOME/.android/e2e_x86.log" 2>&1 </dev/null &) && adb -s emulator-5554 wait-for-device && until [ "$(adb -s emulator-5554 shell getprop sys.boot_completed | tr -d '\r')" = "1" ]; do sleep 2; done && adb -s emulator-5554 shell wm size 720x1600 && adb -s emulator-5554 shell wm density 280 && echo "Emulator ready: GPU host, 720x1600, density 280"

  It uses `-gpu host`, a fixed port, no snapshot (clean boot each time), and sets the screen to 720x1600 at density 280. Emulator log: `~/.android/e2e_x86.log`.
- `ANDROID_SERIAL=emulator-5554 ./build_and_install.sh` installs, and the human says the app appears to run. NOT yet verified from logcat: no `UnsatisfiedLinkError`, `MainApplication` init OK. Check `adb -s emulator-5554 logcat -d -s MainApplication:V SyncCore:V AndroidRuntime:E`.
- HARD RULE: always target `-s emulator-5554`. The human's wireless phone (`192.168.0.118:40431`) may be attached. Never run adb commands without `-s`, never disconnect or touch the phone.

### Decision 1: fork vs flag -> recommended IN-TREE, OPT-IN (human has not said yes yet)
This reverses the earlier "new directory" recommendation. Reasons:
- `complete_e2e/tester/support/` and `e2e_android_tests/support/` are both top-level Python packages named `support`, each with its own `conftest.py`, so importing both cannot work.
- The orchestrator runs ONE server per run and hard-codes `tester/`. Tests reset the world with window events (`wipe_server`, `reset_everything`), not by restarting the server. A fork would copy six Rust files plus `fresh_world`, `db.py`, popup, narrate and speed helpers.
- The orchestrator already forwards argv and the environment, so `ANDROID_SERIAL=emulator-5554 c r -- -k android` needs no Rust change. `SERVER_PORT` is already in the env.
Plan inside `complete_e2e/tester/`:
- `tests/test_008_android/` for the tests.
- `support/android/` (namespaced subpackage): a small copy of the Appium/adb pieces needed (driver, ui primitives, logcat, adb helpers). Do NOT import `e2e_android_tests/support` (name collision, the "don't edit that tree" rule, physical-device assumptions).
- Android fixtures SKIP when `ANDROID_SERIAL` is unset, and Appium/adb imports are lazy, so a plain `c r` is unchanged.
- The `.venv` needs `Appium-Python-Client`. The fixture must start and stop the Appium server (see `run-ui-tests.sh`, including the nvm PATH hack).
- Android timeouts are named constants beside the call sites (allowed by `how_to_write_tests.md`). Add a `speed_config.json` entry per module.

### Decision 2: debug-only server URL override -> recommended, human has not said yes yet
Problem: after `pm clear` the app dials `BuildConfig.SERVER_URL_DEFAULT` (`ws://192.168.0.177:3000/ws`, from local.properties), not the test server's random port. A broadcast after launch loses the race with `connectToSocket` (started in `MainApplication.onCreate`).
Design:
- `serverUrlOverride(): String?` defined in `android_app/app/src/debug/java/z/zndroid/...` (reads `files/server_url_override` in the app's data dir) and in a NEW `src/release/` source set (returns null). `Core.kt` line: `val url = serverUrlOverride() ?: stored ?: mintServerUrl()`. Never persist the override. Do not use an `if (BuildConfig.DEBUG)` guard in `src/main` (the reading code would still ship in release).
- Harness writes the file with `adb -s emulator-5554 shell run-as z.zndroid ...` (needs `mkdir -p files` first after `pm clear`; unverified), content `ws://127.0.0.1:<SERVER_PORT>/ws`, plus `adb -s emulator-5554 reverse tcp:<SERVER_PORT> tcp:<SERVER_PORT>`. Same port both sides keeps parallel runs possible. The server's bind address does not matter with `adb reverse`.
- Risks: (1) silent fallback to the real dev server at 192.168.0.177 if the override fails; the harness must verify a NEW row in the e2e db `registered_users` right after launch and abort if it is missing. (2) `run-as` on a cleared app (dir missing). (3) Teardown must delete the override and `adb reverse --remove`. (4) The release stub is untested; run `./gradlew :app:compileReleaseKotlin` once after adding it, because `build_and_install.sh` builds debug only.
- Rejected: writing `server_url` into the DB after launch (race); pinning the server to port 3000 + 10.0.2.2 (breaks parallel runs, needs a 0.0.0.0 bind); editing `local.properties` (also changes the phone build).

### Facts learned from the web helpers (read this session)
- `support/setup_page.py::bring_up_registered(page, port, prefix)` lands a page at /Menu from /custom_port_setting_page, /setup or /Menu. `reset_everything` reloads to /setup.
- Web events: `wipe_server`, `reset_everything`, `insert_three_pages`, `enter_lonewolf`, `read_titles` (-> `window.__read_titles__`), `read_client_state`, `read_conn_state`, `show_popup`. Popup log: `window.__popup_log__`, `assert_no_error_popups`.
- `support/timeouts.py`: DEFAULT_SECS 2.0, `ms()` / `secs()`. `support/speed.py`: `speed.sleep`, `speed.budget`; per-module multiplier from `tester/speed_config.json` (keys are test module or function names).
- `fresh_world_with_three_pages(stage)` needs the two-browser stage, so it is NOT reusable as is for web+Android. Write an Android-friendly variant: one web page, wipe server, `reset_everything` + `bring_up_registered`, `insert_three_pages`, `wait_until_server_has_pages(3)`.
- Order matters: wipe the server BEFORE the app's first launch. A running Android client that sees a wipe goes Lonewolf with an "out of sync" error popup.
- Server tables worth querying (db at `/tmp/zakken_e2e_world.sqlite`): `registered_users`, `pages`, `love_letters_from_clients`.
- `two_browser_stage` closes the shared `page` fixture; the single `web_app` fixture is session-scoped and fine for a web+Android test.

### Server crate layout (zakken_server/server_side/server_core/src)
`main.rs`, `setup.rs`, `socket.rs`, `lib.rs`, `allowed_requests/*` (login, register, wipe_dataset, send_love_letter, ack, get_my_unsent_letters, reconcile requests ...), `telephone/`. The bind address is probably in `socket.rs` or `setup.rs`. STILL UNREAD; `adb reverse` makes it irrelevant for the plan above, but read it anyway before assuming 127.0.0.1 or 0.0.0.0.

### Still open / next steps
1. Human says yes/no to Decision 1 and Decision 2.
2. Verify the app on the emulator from logcat (see above). If `UnsatisfiedLinkError`, fix the x86_64 libs first.
3. Implement the override (debug + release source sets, one line in `Core.kt`), compile release once.
4. Build `support/android/` + fixtures + Test #1 (web inserts three pages; Android launches after a clean `pm clear`; assert the three titles appear in the nav via Appium, no lonewolf banner, no `GlobalPopup` logcat lines, plus a new `registered_users` row).
5. Optional: Android block content via pulling `my_database.db` (+ -wal) with `run-as` (path and a host `sqlite3` unconfirmed). Block text is likely not in the accessibility tree (CM6 WebViews).
6. Test #2 (reverse direction: Android connected and empty, web pushes pages) targets the known "start over fresh" bug in todo.md.
