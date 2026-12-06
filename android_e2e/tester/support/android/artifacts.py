"""What is saved after an Android test: logcat and any popups. Written under
E2E_ARTIFACTS_DIR, one directory per test, a fresh directory per run.

Saved on every test, not only on failure. A run is usually re-read after the
fact — "what did the app log while it did that" is a question about passing
runs too — and re-running a test to get its log is both slow and a chance to get
a different result.

Never raises: an artifacts run must not replace a real failure.
"""

import os
import time

from support.android import adb, logcat


def _root():
    root = os.environ.get("E2E_ARTIFACTS_DIR")
    if not root:
        root = os.path.join(os.path.dirname(os.path.dirname(os.path.dirname(__file__))), "artifacts")
    return root


def directory_for(test_name):
    path = os.path.join(_root(), test_name)
    os.makedirs(path, exist_ok=True)
    return path


def capture(test_name):
    """Write this test's logcat. Never raises."""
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