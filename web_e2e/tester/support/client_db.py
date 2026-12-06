"""Read helpers for the client's local db. Each one fires the app's
matching read event, then polls a window global the app fills in."""

import json
import time

from playwright.sync_api import Page


def read_titles(page: Page) -> list[str]:
    from support import speed
    page.evaluate("window.__read_titles__ = null")
    page.evaluate("window.dispatchEvent(new CustomEvent('read_titles'))")
    deadline = time.time() + speed.budget(4.0)
    while time.time() < deadline:
        raw = page.evaluate("window.__read_titles__")
        if raw is not None:
            return json.loads(raw)
        time.sleep(0.1)
    raise AssertionError("read_titles did not populate window.__read_titles__ in time")

def read_client_state(page: Page) -> dict:
    page.evaluate("window.__client_state__ = null")
    page.evaluate("window.dispatchEvent(new CustomEvent('read_client_state'))")
    deadline = time.time() + 4
    while time.time() < deadline:
        raw = page.evaluate("window.__client_state__")
        if raw is not None:
            return json.loads(raw)
        time.sleep(0.1)
    raise AssertionError("read_client_state did not populate in 4s")


def wait_until_page_ids(page: Page, wanted: list[str], timeout_secs: float = None) -> None:
    """Polls read_client_state until the local page ids match `wanted`.

    A read that comes back empty-handed means the app is still mounting its
    window listeners after a reload, so it is retried rather than failed;
    only the deadline ends the wait."""
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    deadline = time.time() + timeout_secs
    seen: list[str] = []
    while time.time() < deadline:
        try:
            seen = sorted(p["page_id"] for p in read_client_state(page)["pages"])
        except AssertionError:
            pass
        else:
            if seen == sorted(wanted):
                return
        time.sleep(0.1)
    raise AssertionError(f"client page ids never became {sorted(wanted)}, last saw {seen}")
