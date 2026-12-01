"""The Android app as the harness drives it: lifecycle over adb, a
command bus to the app (see CONTRACT.md) and the logcat/popup checks.

Nothing here reads the emulator serial from the environment; every adb
call goes through support.android.adb.
"""

import json
import time
import uuid

import pytest

from support.android import adb, artifacts, logcat
from support.db import query

# The app data dir is where run-as writes the override and the command
# bus's reply files.
OVERRIDE_PATH = "files/server_url_override"
OUT_DIR = "files/e2e_out"

from support.timeouts import secs as _default_secs

# Every app-side wait uses the project default of 2 s. Not measured; if a
# real run shows the launch needs longer, raise it here once and say why.
OVERRIDE_LINE_TIMEOUT_SECS = _default_secs()
BUS_REPLY_TIMEOUT_SECS = _default_secs()
REGISTRATION_TIMEOUT_SECS = _default_secs()


class CommandError(AssertionError):
    """The app answered ok:false, or did not answer at all."""

    def __init__(self, name, code, detail):
        self.name = name
        self.code = code
        self.detail = detail
        super().__init__(f"Android command {name!r} failed: {code}: {detail}")


class AndroidApp:
    def __init__(self, server_port):
        self.server_port = int(server_port)
        self.override_url = f"ws://127.0.0.1:{self.server_port}/ws"
        self.contract = None
        self.commands = ()
        self._probed = False
        self._logcat_cleared_at = 0.0

    # ---- lifecycle -------------------------------------------------

    def fresh_start(self):
        """Force-stop, wipe the app's data, write the override, add the
        reverse rule, start the app, and prove it registered a new user on
        this run's server."""
        self._force_stop()
        adb.shell(f"pm clear {adb.PACKAGE}", check=False)
        adb.shell(
            f"pm grant {adb.PACKAGE} android.permission.POST_NOTIFICATIONS", check=False
        )
        self._write_override()
        self._assert_override_written()
        adb.reverse(f"tcp:{self.server_port}")

        logcat.reset_buffer_size_once()
        logcat.clear()
        self._logcat_cleared_at = time.time()

        users_before = count_registered_users()
        self._launch()
        logcat.wait_for_override_line(self.override_url, OVERRIDE_LINE_TIMEOUT_SECS)
        self._wait_until_a_new_user_registered(users_before)
        if not self._probed:
            self._probed = True
            self.probe_capabilities()

    def restart(self):
        """Force-stop and start again, keeping the app's data and the
        override. Re-checks the override file first, because a leftover
        `pm clear` from a crashed run would leave the app without it and
        send it at the dev server instead."""
        self._force_stop()
        self._assert_override_written()
        logcat.clear()
        self._logcat_cleared_at = time.time()
        self._launch()
        logcat.wait_for_override_line(self.override_url, OVERRIDE_LINE_TIMEOUT_SECS)

    def stop(self):
        """Removes everything this app adds to the device."""
        remove_override()
        adb.remove_reverse(f"tcp:{self.server_port}")
        self._force_stop()

    # ---- command bus -----------------------------------------------

    def cmd(self, name, **args):
        """One adb round trip to the app. Raises CommandError on a
        rejection, a missing reply, or a dead app process."""
        request_id = uuid.uuid4().hex
        args_b64 = _b64({"args": args}) if args else ""
        extras = f"--es cmd {name} --es req {request_id}"
        if args_b64:
            extras += f" --es args_b64 {args_b64}"
        adb.shell(
            f"am broadcast -a {CONTRACT_ACTION} -p {adb.PACKAGE} {extras} >/dev/null",
            check=False,
        )
        reply = self._wait_for_reply(request_id)
        if not reply.get("ok"):
            raise CommandError(
                name, reply.get("error", "unknown"), reply.get("detail", "")
            )
        return reply.get("data") or {}

    def has(self, *names):
        return all(n in self.commands for n in names)

    def require(self, *names):
        """Skips the test if the app did not implement a command.
        E2E_STRICT_CAPS=1 turns that into a failure, which is what a run
        with the receiver landed should use."""
        missing = [n for n in names if n not in self.commands]
        if not missing:
            return
        message = (
            f"Android debug command(s) missing: {', '.join(missing)}. "
            "Implement them per e2e_android_tests/CONTRACT.md."
        )
        if _env_is_strict():
            raise AssertionError(message)
        pytest.skip(message)

    def probe_capabilities(self):
        """One-time session probe. Caches the implemented command set and
        prints a have/missing table so a test run says what it can do."""
        try:
            data = self.cmd("ping")
        except Exception as e:
            self.contract = None
            self.commands = ()
            print(f"### android capabilities: ping failed ({e})")
            return
        self.contract = data.get("contract")
        self.commands = tuple(data.get("commands") or ())
        wanted = (
            "ping",
            "conn_state",
            "client_state",
            "pages",
            "blocks",
            "focus_block",
            "kv",
            "enter_lonewolf",
            "outbox",
        )
        have = [c for c in wanted if c in self.commands]
        missing = [c for c in wanted if c not in self.commands]
        print(f"### android contract={self.contract} have={have} missing={missing}")

    # ---- convenience wrappers over the bus -------------------------

    def conn_state(self):
        return self.cmd("conn_state").get("state")

    def client_state(self):
        return self.cmd("client_state")

    def pages(self):
        return self.cmd("pages").get("pages") or []

    def blocks(self, page_id):
        return self.cmd("blocks", page_id=page_id).get("blocks") or []

    def focus_block(self, block_id, offset=None):
        """Focus a block's editor so `adb shell input text` types into it.
        `offset` places the caret first (UTF-16). Raises CommandError if the
        block's page isn't open."""
        args = {"block_id": block_id}
        if offset is not None:
            args["offset"] = int(offset)
        return self.cmd("focus_block", **args)

    def enter_lonewolf(self):
        return self.cmd("enter_lonewolf").get("state")

    def kv_get(self, key):
        return self.cmd("kv", op="get", key=key).get("value")

    def kv_set(self, key, value):
        self.cmd("kv", op="set", key=key, value=value)

    def outbox_size(self):
        return self.cmd("outbox").get("unsent_letters")

    def edit(self, block_id, ops, interval_ms=30):
        return self.cmd("edit", block_id=block_id, ops=ops, interval_ms=interval_ms)

    def leave_lonewolf_via_reconcile(self):
        pytest.xfail(
            "no way out of lonewolf on Android: reconcile is not built, and there is "
            "no leave_lonewolf command. See CONTRACT.md."
        )

    def hold_write_lock(self):
        pytest.xfail("the app has no way to hold its WriteLock for a test. See CONTRACT.md.")

    # ---- internals -------------------------------------------------

    def _launch(self):
        """Starts the activity and returns at once. Every caller waits for
        a fact it needs (the logcat line, the server row) rather than for a
        fixed settle, so a fast launch costs nothing and a slow one is not
        cut short."""
        adb.shell(f"am start -n {adb.PACKAGE}/.MainActivity", check=False)

    def _force_stop(self):
        adb.shell(f"am force-stop {adb.PACKAGE}", check=False)

    def _write_override(self):
        adb.run_as("mkdir -p files", check=False)
        adb.run_as(f"printf %s {self.override_url} > {OVERRIDE_PATH}")
        adb.run_as(f"mkdir -p {OUT_DIR}", check=False)

    def _assert_override_written(self):
        got = adb.run_as(f"cat {OVERRIDE_PATH}")
        if got != self.override_url:
            raise AssertionError(
                f"the override file holds {got!r}, expected {self.override_url!r}. "
                "The app would dial the wrong server."
            )

    def _wait_until_a_new_user_registered(self, users_before):
        deadline = time.time() + REGISTRATION_TIMEOUT_SECS
        while time.time() < deadline:
            if count_registered_users() > users_before:
                return
            time.sleep(0.2)
        crashes = logcat.crash_lines()
        detail = (" ;; ".join(crashes[:3])) if crashes else "no crash lines in logcat"
        raise AssertionError(
            "no new row appeared in registered_users within "
            f"{REGISTRATION_TIMEOUT_SECS}s after launch, so the app did not register on "
            f"this run's server. It may have fallen back to the dev server. {detail}"
        )

    def _wait_for_reply(self, request_id):
        path = f"{OUT_DIR}/{request_id}.json"
        deadline = time.time() + BUS_REPLY_TIMEOUT_SECS
        while time.time() < deadline:
            raw = adb.run_as(f"cat {path} && rm -f {path}", check=False)
            if raw.startswith("{"):
                try:
                    return json.loads(raw)
                except json.JSONDecodeError as e:
                    raise AssertionError(
                        f"the app's reply for {request_id} is not valid JSON: {e}. Raw: {raw[:400]}"
                    )
            time.sleep(0.2)
        alive = adb.shell(f"pidof {adb.PACKAGE}", check=False)
        raise AssertionError(
            f"no reply to android command {request_id} within {BUS_REPLY_TIMEOUT_SECS}s "
            f"(app process {'alive' if alive else 'dead'})."
        )


CONTRACT_ACTION = "z.zndroid.debug.E2E"


def _b64(obj):
    import base64

    return base64.b64encode(json.dumps(obj).encode()).decode()


def _env_is_strict():
    import os

    return os.environ.get("E2E_STRICT_CAPS") == "1"


def count_registered_users():
    return query("SELECT COUNT(*) FROM registered_users")[0][0]


def remove_override():
    adb.run_as(f"rm -f {OVERRIDE_PATH}", check=False)
