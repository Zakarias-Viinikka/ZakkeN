"""The tester's only door to adb.

Every call carries `-s emulator-5554`. The serial is a constant, never read
from the environment, and callers cannot pass their own: the first argument
must be a whitelisted subcommand, and anything starting with '-' is refused.
test_000 greps the tester source for other adb uses.
"""

import shlex
import subprocess

SERIAL = "emulator-5554"
PACKAGE = "z.zndroid"

# Subcommands the harness is allowed to run. reverse is here for the
# tcp rule that points the app's 127.0.0.1 back at the PC's server.
ALLOWED_SUBCOMMANDS = ("shell", "exec-out", "logcat", "reverse")


class AdbError(RuntimeError):
    pass


from support.timeouts import secs as _default_secs

# Every adb subprocess gets the project default. A slow device command is
# a symptom, not something to wait through.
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
    proc = subprocess.run(
        ["adb", "-s", SERIAL, *args],
        capture_output=True,
        text=True,
        timeout=timeout,
    )
    if check and proc.returncode != 0:
        raise AdbError(
            f"adb {args!r} exited {proc.returncode}: {proc.stderr.strip() or proc.stdout.strip()}"
        )
    return proc


def shell(command, timeout=None, check=True):
    """One device command, returned as trimmed text. Device-side output
    uses CRLF; callers get it stripped."""
    out = _run(["shell", command], timeout=timeout, check=check).stdout
    return out.replace("\r\n", "\n").strip()


def exec_out(command, timeout=None):
    """One device command, raw bytes back. Use this for anything read back
    as data (uiautomator dumps); plain `shell` mangles line endings."""
    proc = subprocess.run(
        ["adb", "-s", SERIAL, "exec-out", command],
        capture_output=True,
        timeout=timeout,
    )
    if proc.returncode != 0:
        raise AdbError(
            f"adb exec-out {command!r} exited {proc.returncode}: "
            f"{proc.stderr.decode(errors='replace').strip()}"
        )
    return proc.stdout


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
