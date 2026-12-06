"""The app's logcat, as the harness sees it: the override line that proves
the app dialed the test server, global popups, and the crash markers."""

import re
import time

from support.android import adb

# Every marker here means the app is broken for the rest of the run.
# "AndroidRuntime" is deliberately NOT here: it appears on every JVM
# startup line ("START com.android.internal.os.RuntimeInit"), so it
# matched healthy launches.
CRASH_MARKERS = (
    "FATAL EXCEPTION",
    "panicked",
    "UnsatisfiedLink",
    "DB init failed",
    "ANR in z.zndroid",
)

# `I/GlobalPopup: message` or `E/GlobalPopup: message` in threadtime format.
_POPUP_LINE = re.compile(r"^[A-Z]/GlobalPopup\s*\(\s*\d+\):\s(.*)$")

from support.timeouts import secs as _default_secs

# A single logcat dump takes well under a second. Uses the project default.
_DUMP_TIMEOUT_SECS = _default_secs()


def reset_buffer_size_once():
    """Bigger ring buffer so a multi-minute test's start is still in the
    dump at the end. Fails on old devices; not worth caring about."""
    adb._run(["logcat", "-G", "16M"], check=False)


def clear():
    adb._run(["logcat", "-c"], check=False)


def dump(lines=4000):
    proc = adb._run(
        ["logcat", "-d", "-v", "threadtime", "-t", str(lines)],
        timeout=_DUMP_TIMEOUT_SECS,
        check=False,
    )
    return proc.stdout.replace("\r\n", "\n")


def popups():
    """Every GlobalPopup logged since the buffer was cleared, as
    (kind, message) with kind 'info' or 'error'."""
    return popups_from(dump())


def popups_from(text):
    """popups() for a dump the caller already has. A failure summary reads
    the log once and asks it several questions."""
    found = []
    for line in text.splitlines():
        match = _POPUP_LINE.match(line.strip())
        if not match:
            continue
        kind = "error" if line.lstrip().startswith("E/") else "info"
        found.append((kind, match.group(1)))
    return found


def crash_lines():
    return [
        line
        for line in dump().splitlines()
        if any(marker in line for marker in CRASH_MARKERS)
    ]


def wait_for_override_line(url, timeout_secs):
    """Waits for `SyncCore: using server url override: <url>`, the only
    proof the app is talking to this run's server and not the dev one.
    Fails immediately if the app crashed first."""
    deadline = time.time() + timeout_secs
    while time.time() < deadline:
        out = dump()
        if f"using server url override: {url}" in out:
            return
        crashes = [l for l in out.splitlines() if any(m in l for m in CRASH_MARKERS)]
        if crashes:
            raise AssertionError(
                "the app crashed before it logged the server url override: "
                + " ;; ".join(crashes[:3])
            )
        time.sleep(0.2)
    raise AssertionError(
        f"the app never logged 'using server url override: {url}' within {timeout_secs}s.\n"
        "What the app logged about its own sync setup instead:\n"
        + ("\n".join(sync_lines(limit=20)) or "(nothing from SyncCore / MainApplication / SyncListener)")
    )


SYNC_TAGS = ("SyncCore", "MainApplication", "SyncListener", "SyncLogin")


def sync_lines(limit=20):
    """The app's own lines about connecting and logging in, oldest last.
    What a failed wait should show: whether it dialed another url, never got
    as far as the socket, or died on the way."""
    out = []
    for line in dump().splitlines():
        if any(f"{tag}:" in line or f"{tag} " in line for tag in SYNC_TAGS):
            out.append(line.strip())
    return out[-limit:]
