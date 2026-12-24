"""The tester's only door to adb.

Every call carries `-s emulator-5554`. The serial is a constant, never read
from the environment, and callers cannot pass their own: the first argument
must be a whitelisted subcommand, and anything starting with '-' is refused.
test_000 greps the tester source for other adb uses.
"""

import shlex
import subprocess
import xml.etree.ElementTree as ET

SERIAL = "emulator-5554"
PACKAGE = "z.zndroid"

# Subcommands the harness is allowed to run.
ALLOWED_SUBCOMMANDS = ("shell", "logcat", "reverse")


class AdbError(RuntimeError):
    pass


from support.timeouts import secs as _default_secs

DEFAULT_TIMEOUT_SECS = _default_secs()


def _run(args, timeout=None, check=True):
    if timeout is None:
        timeout = DEFAULT_TIMEOUT_SECS
    if not args:
        raise AdbError("adb called with no arguments")
    subcommand = args[0]
    if subcommand.startswith("-"):
        raise AdbError(
            f"first adb argument must be a subcommand, not a flag: {subcommand!r}. "
            "The serial is fixed in support/android/adb.py."
        )
    if subcommand not in ALLOWED_SUBCOMMANDS:
        raise AdbError(
            f"adb subcommand {subcommand!r} is not whitelisted in support/android/adb.py"
        )
    try:
        proc = subprocess.run(
            ["adb", "-s", SERIAL, *args],
            capture_output=True,
            text=True,
            timeout=timeout,
        )
    except subprocess.TimeoutExpired as e:
        # Name the command, the budget and the device on the way out, so the
        # failure says whether adb hung or the device is gone.
        out = (e.stdout or b"").decode(errors="replace") if isinstance(e.stdout, bytes) else (e.stdout or "")
        err = (e.stderr or b"").decode(errors="replace") if isinstance(e.stderr, bytes) else (e.stderr or "")
        try:
            devices = subprocess.run(
                ["adb", "devices"], capture_output=True, text=True, timeout=5
            ).stdout.strip()
        except Exception as device_error:
            devices = f"(adb devices failed: {device_error})"
        raise AdbError(
            f"adb {args[0]} timed out after {timeout}s: {args[1]!r}"
            + (f"; stdout={out.strip()[:200]!r}" if out.strip() else "")
            + (f"; stderr={err.strip()[:200]!r}" if err.strip() else "")
            + f"; devices={devices!r}"
        ) from e
    if check and proc.returncode != 0:
        raise AdbError(
            f"adb {args!r} exited {proc.returncode}: {proc.stderr.strip() or proc.stdout.strip()}"
        )
    return proc


def shell(command, timeout=None, check=True):
    """One device command, returned as trimmed text. Device-side output
    uses CRLF; callers get it stripped.
    Restricted to first tokens: am, pm, pidof, run-as, input (only with text or keyevent)."""
    parts = shlex.split(command)
    if not parts:
        raise AdbError("empty shell command")
    first = parts[0]
    allowed_first = ("am", "pm", "pidof", "run-as", "input", "dumpsys")
    if first not in allowed_first:
        raise AdbError(
            f"adb shell command {command!r} starts with {first!r}, which is not whitelisted "
            f"(allowed: {allowed_first})"
        )
    if first == "input":
        if len(parts) < 2 or parts[1] not in ("text", "keyevent"):
            raise AdbError(
                f"adb shell input command {command!r} is restricted to text or keyevent subcommands"
            )
    out = _run(["shell", command], timeout=timeout, check=check).stdout
    return out.replace("\r\n", "\n").strip()


def ime_shown():
    """True when the soft keyboard is up (read from dumpsys input_method)."""
    out = _run(["shell", "dumpsys input_method"]).stdout
    return "mInputShown=true" in out


def approved_ui_dump():
    """The single approved screen read exemption. Returns parsed XML ElementTree root."""
    proc = subprocess.run(
        ["adb", "-s", SERIAL, "exec-out", "uiautomator dump /dev/tty"],
        capture_output=True,
        timeout=5.0,
    )
    if proc.returncode != 0:
        raise AdbError(
            f"approved_ui_dump exited {proc.returncode}: "
            f"{proc.stderr.decode(errors='replace').strip()}"
        )
    raw = proc.stdout
    text = raw.decode(errors="replace")
    start = text.find("<")
    if start < 0:
        raise AdbError(f"uiautomator returned no XML: {text[:200]!r}")
    end = text.rfind("</hierarchy>")
    if end >= 0:
        text = text[start : end + len("</hierarchy>")]
    else:
        text = text[start:]
    return ET.fromstring(text)


def run_as(script, timeout=None, check=True):
    """Runs `script` as the app's uid inside its data dir, via run-as.
    The script is quoted as one argument so `&&` and redirections work."""
    quoted = shlex.quote(script)
    return shell(f"run-as {PACKAGE} sh -c {quoted}", timeout=timeout, check=check)


def reverse(spec):
    return _run(["reverse", spec, spec]).stdout.strip()


def remove_reverse(spec):
    return _run(["reverse", "--remove", spec], check=False).stdout.strip()


def list_reverses():
    return _run(["reverse", "--list"], check=False).stdout.strip()