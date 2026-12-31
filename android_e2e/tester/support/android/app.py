"""The Android app as the harness drives it: lifecycle over adb, a
command bus to the app and the logcat/popup checks.

Nothing here reads the emulator serial from the environment; every adb
call goes through support.android.adb.
"""

import json
import time
import uuid

import pytest

from support.android import adb, artifacts, logcat
from support.android.adb import AdbError
from support.db import query

OVERRIDE_PATH = "files/server_url_override"
OUT_DIR = "files/e2e_out"

from support.timeouts import secs as _default_secs

OVERRIDE_LINE_TIMEOUT_SECS = _default_secs()
BUS_REPLY_TIMEOUT_SECS = _default_secs()
REGISTRATION_TIMEOUT_SECS = _default_secs()

REPLY_POLL_SECS = 0.05
_DEFAULT_STEPS_BUDGET_SECS = 20.0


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
        self._force_stop()
        self._assert_override_written()
        logcat.clear()
        self._logcat_cleared_at = time.time()
        self._launch()
        logcat.wait_for_override_line(self.override_url, OVERRIDE_LINE_TIMEOUT_SECS)

    def stop(self):
        remove_override()
        adb.remove_reverse(f"tcp:{self.server_port}")
        self._force_stop()

    def is_running(self):
        return adb.shell(f"pidof {adb.PACKAGE}", check=False) != ""

    def clear_logcat(self):
        logcat.clear()
        self._logcat_cleared_at = time.time()

    # ---- command bus -----------------------------------------------

    def cmd(self, name, _timeout=None, **args):
        request_id = uuid.uuid4().hex
        args_b64 = _b64({"args": args}) if args else ""
        extras = f"--es cmd {name} --es req {request_id}"
        if args_b64:
            extras += f" --es args_b64 {args_b64}"
        try:
            adb.shell(
                f"am broadcast -a {CONTRACT_ACTION} -p {adb.PACKAGE} {extras} >/dev/null",
                check=False,
            )
        except AdbError as e:
            # The broadcast is fire-and-forget: on a busy emulator the shell
            # call can run past the timeout even though the command was
            # delivered. Keep waiting for the reply, whose timeout names the
            # command and whether the app is alive.
            print(f"### ANDROID broadcast for cmd={name} took too long; still waiting for its reply: {e}")
        reply = self._wait_for_reply(request_id, _timeout, name)
        if not reply.get("ok"):
            code = reply.get("error", "unknown")
            detail = reply.get("detail", "")
            if code == "unknown_cmd":
                raise CommandError(
                    name, code, f"{detail} (unknown command: rebuild debug APK with new commands)"
                )
            raise CommandError(name, code, detail)
        return reply.get("data") or {}

    def has(self, *names):
        return all(n in self.commands for n in names)

    def require(self, *names):
        missing = [n for n in names if n not in self.commands]
        if not missing:
            return
        message = (
            f"Android debug command(s) missing: {', '.join(missing)}. "
            "Implement them per CONTRACT.md."
        )
        if _env_is_strict():
            raise AssertionError(message)
        pytest.skip(message)

    def probe_capabilities(self):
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
            "run_steps",
            "await_page_ready",
            "await_block_text",
            "editor_state",
            "kv",
            "enter_lonewolf",
            "outbox",
            "create_page",
            "rename_page",
            "disable_page",
            "enable_page",
            "disabled_pages",
            "nav_state",
            "open_page",
            "go_back",
            "await_pages",
            "wikilink_labels",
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
        args = {"block_id": block_id}
        if offset is not None:
            args["offset"] = int(offset)
        return self.cmd("focus_block", _timeout=_DEFAULT_STEPS_BUDGET_SECS, **args)

    def tap(self, block_id, fraction):
        """One real tap on a block's editor, at `fraction` along its text
        (0 = start, 1 = end), dispatched into the window from inside the app.
        Returns the point and the selection right after the tap."""
        return self.cmd(
            "tap",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            block_id=block_id,
            fraction=float(fraction),
        )

    def double_tap(self, block_id, gap_ms=None, fraction=None, hold_ms=None):
        """Two real taps on a block's editor, dispatched into the window from
        inside the app. The live suite never injects touches through adb's
        input command, so the gesture goes through the debug bus. `hold_ms` is
        how long each tap stays down, the way a finger does."""
        args = {"block_id": block_id}
        if gap_ms is not None:
            args["gap_ms"] = int(gap_ms)
        if fraction is not None:
            args["fraction"] = float(fraction)
        if hold_ms is not None:
            args["hold_ms"] = int(hold_ms)
        return self.cmd("double_tap", _timeout=_DEFAULT_STEPS_BUDGET_SECS, **args)

    def hold(self, block_id, fraction=0.6, hold_ms=800):
        """A finger down on the block, stays hold_ms, lifts. Not a click."""
        return self.cmd(
            "hold",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            block_id=block_id,
            fraction=float(fraction),
            hold_ms=int(hold_ms),
        )

    def drag(self, block_id, fraction=0.6, dy=-500, duration_ms=600):
        """A finger down on the block, slides dy pixels (negative = up), lifts. Not a click."""
        return self.cmd(
            "drag",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            block_id=block_id,
            fraction=float(fraction),
            dy=int(dy),
            duration_ms=int(duration_ms),
        )

    def receiving_input(self, block_id=None):
        """Test hook: turn the keyboard gate off, or on for a block."""
        args = {}
        if block_id is not None:
            args["block_id"] = block_id
        return self.cmd("receiving_input", **args)

    def press_menu_button(self, label, after_ms=None):
        """Press a button of the special menu with a real touch at its on-screen
        box, dispatched into the window from inside the app, so the button's own
        onClick runs. Release nothing here; the app must be a debug build."""
        args = {"label": label}
        if after_ms is not None:
            args["after_ms"] = int(after_ms)
        return self.cmd("press_menu_button", _timeout=_DEFAULT_STEPS_BUDGET_SECS, **args)

    def enter_lonewolf(self):
        return self.cmd("enter_lonewolf").get("state")

    def kv_get(self, key):
        return self.cmd("kv", op="get", key=key).get("value")

    def kv_set(self, key, value):
        self.cmd("kv", op="set", key=key, value=value)

    def outbox_size(self):
        return self.cmd("outbox").get("unsent_letters")

    def create_page(self, title):
        return self.cmd("create_page", title=title, _timeout=_DEFAULT_STEPS_BUDGET_SECS).get("page_id")

    def rename_page(self, page_id, title):
        self.cmd("rename_page", page_id=page_id, title=title, _timeout=_DEFAULT_STEPS_BUDGET_SECS)

    def disable_page(self, page_id):
        """Hide a page. Same function the menu row's eye calls."""
        self.cmd("disable_page", page_id=page_id, _timeout=_DEFAULT_STEPS_BUDGET_SECS)

    def enable_page(self, page_id):
        """Un-hide a page. Same function the Disabled Pages row's eye calls."""
        self.cmd("enable_page", page_id=page_id, _timeout=_DEFAULT_STEPS_BUDGET_SECS)

    def disabled_pages(self):
        """The read behind the Disabled Pages screen, split into the main-menu
        box and the other box."""
        data = self.cmd("disabled_pages")
        return data.get("main_menu") or [], data.get("other") or []

    def open_page(self, page_id):
        return self.cmd("open_page", page_id=page_id, _timeout=_DEFAULT_STEPS_BUDGET_SECS)

    def go_back(self):
        return self.cmd("go_back", _timeout=_DEFAULT_STEPS_BUDGET_SECS)

    def nav_state(self):
        return self.cmd("nav_state")

    # ---- markers ---------------------------------------------------

    def place_marker(self, page_id, block_id, which):
        """Put marker 1 or 2 where the caret of block_id is.

        Calls the same function the special menu's Marker 1 / Marker 2 buttons
        call: the block half is the focused block, the position half is read out
        of the live editor.
        """
        return self.cmd(
            "place_marker",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            page_id=page_id,
            block_id=block_id,
            which=int(which),
        )

    def clear_markers(self, page_id):
        return self.cmd("clear_markers", _timeout=_DEFAULT_STEPS_BUDGET_SECS, page_id=page_id)

    def marker_action(self, page_id, op):
        """Copy, cut, delete or group the span. Same functions the marker menu's
        Copy / Cut / Delete / Group buttons call. `op` is "copy", "cut",
        "delete" or "group"."""
        return self.cmd(
            "marker_action",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            page_id=page_id,
            op=op,
        )

    # ---- groups ----------------------------------------------------

    def toggle_group(self, page_id, block_id):
        """Flip the hidden flag of the group whose start row is block_id. Same
        function the group header's toggle button calls."""
        return self.cmd(
            "toggle_group",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            page_id=page_id,
            block_id=block_id,
        )

    def delete_group_at_caret(self, page_id, block_id):
        """Delete the group whose span contains block_id. Same function the
        special menu's "delete group" row calls."""
        return self.cmd(
            "delete_group_at_caret",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            page_id=page_id,
            block_id=block_id,
        )

    def group_state(self, page_id):
        """The page's rows as the group rules see them: kind, group_id,
        hide_group and whether the row is drawn hidden, plus every group span
        in row order."""
        return self.cmd("group_state", _timeout=_DEFAULT_STEPS_BUDGET_SECS, page_id=page_id)

    def marker_state(self, page_id):
        """Both markers, whether the span is a real selection, and the per-block
        segments in document order."""
        return self.cmd("marker_state", _timeout=_DEFAULT_STEPS_BUDGET_SECS, page_id=page_id)

    def marker_decorations(self, block_id):
        """How many badge-1, badge-2 and highlight elements the block's editor
        actually drew."""
        return self.cmd(
            "marker_decorations",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            block_id=block_id,
        )

    def wikilink_labels(self, block_id):
        """The text drawn in each `.cm-wikilink` span of the block's editor.
        A `[[PageNav|id]]` link is supposed to draw the linked page's title."""
        return self.cmd(
            "wikilink_labels",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            block_id=block_id,
        ).get("labels") or []

    def link_to_existing_page(self, page_id, block_id, target_id):
        """Pick a title in "link to existing page", at block_id's caret."""
        return self.cmd(
            "link_to_existing_page",
            _timeout=_DEFAULT_STEPS_BUDGET_SECS,
            page_id=page_id,
            block_id=block_id,
            target_id=target_id,
        )

    def clipboard_text(self):
        return self.cmd("clipboard_text").get("text") or ""

    # ---- dev checks ------------------------------------------------

    def run_dev_check(self, check_id=None, _timeout=None):
        """Run one in-app dev check by id, or all of them when no id is given.
        The same DevCheckRegistry entries the Dev Tools page runs."""
        if _timeout is None:
            _timeout = _DEFAULT_STEPS_BUDGET_SECS
        if check_id is None:
            return self.cmd("run_dev_check", _timeout=_timeout).get("results") or []
        return self.cmd("run_dev_check", _timeout=_timeout, id=check_id).get("results") or []

    # ---- page load timing --------------------------------------------

    def page_load_timing(self):
        """The milestones of the most recent page open, measured inside the app.
        Offsets are ms from the moment ViewPage's load coroutine started."""
        return self.cmd("page_load_timing")

    def wait_for_page_load_timing(self, page_id, _timeout=None):
        """The timing record for page_id, once every block's editor is ready.

        The command fails with not_ready until a page has finished loading, so a
        miss right after open_page is retried rather than treated as an error.
        """
        if _timeout is None:
            _timeout = _DEFAULT_STEPS_BUDGET_SECS
        deadline = time.time() + _timeout
        last = None
        while time.time() < deadline:
            try:
                record = self.page_load_timing()
            except CommandError as e:
                last = f"{e.code}: {e.detail}"
                record = None
            if record is not None:
                if record.get("page_id") == page_id and record.get("complete"):
                    return record
                last = json.dumps(record)
            time.sleep(REPLY_POLL_SECS)
        raise AssertionError(
            f"no complete page load timing for {page_id} within {_timeout}s (last: {last})"
        )

    def await_pages(self, present=(), absent=(), timeout_ms=None):
        args = {"present": list(present), "absent": list(absent)}
        if timeout_ms is not None:
            args["timeout_ms"] = int(timeout_ms)
        timeout = (timeout_ms / 1000.0 + 5.0) if timeout_ms else _DEFAULT_STEPS_BUDGET_SECS
        return self.cmd("await_pages", _timeout=timeout, **args)

    def wait_until_connected(self, timeout_secs=10.0):
        deadline = time.time() + timeout_secs
        while time.time() < deadline:
            if self.conn_state() == "Connected":
                return
            time.sleep(0.2)
        raise AssertionError(f"Android never reached 'Connected' state within {timeout_secs}s (current: {self.conn_state()})")

    # ---- action system ----------------------------------------------

    def run_steps(self, steps, page_id, pace="burst", settle=True, _timeout=None):
        if _timeout is None:
            _timeout = _steps_budget(steps)
        return self.cmd(
            "run_steps",
            _timeout=_timeout,
            page_id=page_id,
            steps=list(steps),
            pace=pace,
            settle=settle,
        )

    def await_page_ready(self, page_id, _timeout=None):
        if _timeout is None:
            _timeout = _DEFAULT_STEPS_BUDGET_SECS
        return self.cmd("await_page_ready", _timeout=_timeout, page_id=page_id)

    def await_block_text(self, page_id, block_id, text, timeout_ms=None, _timeout=None):
        if _timeout is None:
            _timeout = _DEFAULT_STEPS_BUDGET_SECS
        args = {"page_id": page_id, "block_id": block_id, "text": text}
        if timeout_ms is not None:
            args["timeout_ms"] = int(timeout_ms)
        return self.cmd("await_block_text", _timeout=_timeout, **args)

    def editor_state(self, page_id, _timeout=None):
        if _timeout is None:
            _timeout = _DEFAULT_STEPS_BUDGET_SECS
        return self.cmd("editor_state", _timeout=_timeout, page_id=page_id)

    def leave_lonewolf_via_reconcile(self):
        pytest.xfail("no way out of lonewolf on Android")

    def hold_write_lock(self):
        pytest.xfail("the app has no way to hold its WriteLock")

    # ---- internals -------------------------------------------------

    def _launch(self):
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
            f"this run's server. {detail}"
        )

    def _wait_for_reply(self, request_id, timeout=None, name="?"):
        if timeout is None:
            timeout = BUS_REPLY_TIMEOUT_SECS
        path = f"{OUT_DIR}/{request_id}.json"
        deadline = time.time() + timeout
        while time.time() < deadline:
            try:
                raw = adb.run_as(f"cat {path} && rm -f {path}", check=False)
            except AdbError as e:
                print(f"### ANDROID reply poll for cmd={name} failed (still trying): {e}")
                time.sleep(REPLY_POLL_SECS)
                continue
            if raw.startswith("{"):
                try:
                    return json.loads(raw)
                except json.JSONDecodeError as e:
                    raise AssertionError(
                        f"the app's reply for {request_id} is not valid JSON: {e}. Raw: {raw[:400]}"
                    )
            time.sleep(REPLY_POLL_SECS)
        try:
            alive = adb.shell(f"pidof {adb.PACKAGE}", check=False)
        except AdbError as e:
            raise AssertionError(
                f"no reply to android command cmd={name} req={request_id} within {timeout}s, "
                f"and the app's pid could not be read: {e}"
            ) from e
        raise AssertionError(
            f"no reply to android command cmd={name} req={request_id} within {timeout}s "
            f"(app process {'alive' if alive else 'dead'})."
        )


# ---- step builders ---------------------------------------------------


def type_step(text, gap_ms=0, row=None, block_id=None):
    step = {"op": "type", "text": text}
    if gap_ms:
        step["gap_ms"] = int(gap_ms)
    return _with_block(step, row, block_id)


def key_step(key, row=None, block_id=None):
    return _with_block({"op": "key", "key": key}, row, block_id)


def caret_step(offset, row=None, block_id=None):
    return _with_block({"op": "caret", "offset": int(offset)}, row, block_id)


def clear_step(row=None, block_id=None):
    return _with_block({"op": "clear"}, row, block_id)


def delete_block_step(row):
    return {"op": "delete_block", "row": int(row)}


def move_up_step(row):
    return {"op": "move_up", "row": int(row)}


def move_down_step(row):
    return {"op": "move_down", "row": int(row)}


def pause_step(ms):
    return {"op": "pause", "ms": int(ms)}


def _with_block(step, row, block_id):
    if block_id is not None:
        step["id"] = block_id
    elif row is not None:
        step["row"] = int(row)
    else:
        raise ValueError("a step needs row= or block_id=")
    return step


def _steps_budget(steps):
    total = _DEFAULT_STEPS_BUDGET_SECS
    for step in steps:
        if step.get("op") == "pause":
            total += step.get("ms", 0) / 1000.0
    return total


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