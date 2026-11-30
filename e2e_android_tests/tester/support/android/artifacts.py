"""What is saved when an Android test fails: a screenshot, the current UI
dump and the logcat. Written under E2E_ARTIFACTS_DIR."""

import os
import time

from support.android import adb, logcat


def directory_for(test_name):
    root = os.environ.get("E2E_ARTIFACTS_DIR")
    if not root:
        root = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(__file__))), "artifacts")
    path = os.path.join(root, test_name)
    os.makedirs(path, exist_ok=True)
    return path


def capture(test_name):
    """Never raises: an artifacts run must not replace the real failure."""
    try:
        path = directory_for(test_name)
    except Exception:
        return
    try:
        png = adb.exec_out("screencap -p")
        with open(os.path.join(path, "screen.png"), "wb") as f:
            f.write(png)
    except Exception as e:
        _write(path, "screen_error.txt", f"screencap failed: {e}")
    try:
        dump = adb.exec_out("uiautomator dump /dev/tty")
        with open(os.path.join(path, "ui.xml"), "wb") as f:
            f.write(dump)
    except Exception as e:
        _write(path, "ui_error.txt", f"uiautomator dump failed: {e}")
    try:
        _write(path, "logcat.txt", logcat.dump(lines=20000))
    except Exception:
        pass
    print(f"### artifacts saved to {path} at {time.strftime('%H:%M:%S')}")


def _write(path, name, text):
    try:
        with open(os.path.join(path, name), "w") as f:
            f.write(text)
    except Exception:
        pass
