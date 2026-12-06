"""What is saved when an Android test fails: logcat. Written under E2E_ARTIFACTS_DIR."""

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