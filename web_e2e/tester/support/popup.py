import time

from playwright.sync_api import Page


def popup(page: Page, message: str) -> None:
    """Fires a popup on `page`. A page that is mid-navigation (a reset
    reload, say) throws "Execution context was destroyed"; wait for the
    new document and fire again."""
    escaped = message.replace("\\", "\\\\").replace("'", "\\'")
    for _ in range(20):
        try:
            page.evaluate(
                f"window.dispatchEvent(new CustomEvent('show_popup', {{ detail: '{escaped}' }}))"
            )
            return
        except Exception as e:
            if "Execution context was destroyed" not in str(e):
                raise
            time.sleep(0.1)
    page.evaluate(
        f"window.dispatchEvent(new CustomEvent('show_popup', {{ detail: '{escaped}' }}))"
    )

def assert_no_error_popups(page: Page) -> None:
    raw = page.evaluate("window.__popup_log__ || []")
    errors = [e for e in raw if e.get("kind") == "error"]
    if errors:
        raise AssertionError(
            f"error popups fired: {[e['message'] for e in errors]}"
        )


def clear_popup_log(page: Page) -> None:
    page.evaluate("window.__popup_log__ = []")


def wait_for_popup(page: Page, kind: str, contains: str, timeout_secs: float = None) -> dict:
    """Polls window.__popup_log__ for an entry of `kind` whose message contains
    `contains`, and returns it. Fails with everything the app showed if it
    never turned up.

    `kind` is what the app itself passed: "info", "success", "warning" or
    "error". Narration popups are "info", so asking for "success" is what tells
    an app popup apart from the test talking to itself."""
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    deadline = time.time() + timeout_secs
    seen = []
    while time.time() < deadline:
        seen = page.evaluate("window.__popup_log__ || []")
        for entry in seen:
            if entry.get("kind") == kind and contains in entry.get("message", ""):
                return entry
        time.sleep(0.05)
    raise AssertionError(
        f"no {kind!r} popup containing {contains!r} appeared. "
        f"The app showed: {[e.get('message') for e in seen]}"
    )
