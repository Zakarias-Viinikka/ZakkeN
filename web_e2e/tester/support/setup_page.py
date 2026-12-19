import os
import random
import re

from playwright.sync_api import Page, expect

from support.seconds import seconds
from support.timeouts import ms


def on_setup_page(page: Page) -> bool:
    return page.url.rstrip("/").endswith("/setup")


def set_test_port(page: Page, port: int = None) -> None:
    """The one place the tester sets the server port. The app keeps the port
    in its db (default 3000), which never matches the orchestrator's random
    port, so every fresh context and every wipe of the local db needs this.

    Waits for the setup page to render first. init_all loads the stored port
    after the session id, and a set_port that arrives before that is
    overwritten by the stored value. SetupPage only renders once init is done."""
    if port is None:
        port = int(os.environ["SERVER_PORT"])
    expect(page.locator('[data-testid="username_input"]')).to_be_visible(timeout=ms())
    page.evaluate(f"window.dispatchEvent(new CustomEvent('set_port', {{ detail: {port} }}))")


def setup_page_register(page: Page, name: str) -> None:
    page.fill('[data-testid="username_input"]', name)
    # Wait for web fonts to finish loading. Without this, the paragraph
    # above the button reflows when the font swaps in, and Playwright's
    # stability check can miss the button mid-shift.
    page.evaluate("document.fonts.ready")
    page.click('[data-testid="finish_setup_button"]')
    expect(page).to_have_url(re.compile(r"/Menu$"), timeout=ms())


def bring_up_registered(page: Page, port: int, name_prefix: str, timeout: float = 4.0) -> None:
    """Land the page at /Menu. Handles both entry states:
       - on /setup (fresh context, or after reset_everything / reset_to_version_0
         wiped user_id): set the port, then register.
       - on /Menu (already registered): do nothing.
    A fresh context loads the base URL and the app redirects to /setup.
    """
    # Wait for any in-flight reload or redirect to settle first, otherwise
    # page.url can still be the pre-reset URL (or "/") and we'd pick the
    # wrong state.
    page.wait_for_url(re.compile(r"/(setup|Menu)$"), timeout=ms())

    if on_setup_page(page):
        set_test_port(page, port)
        name = f"{name_prefix}_{random.randint(100000, 999999)}"
        setup_page_register(page, name)
    else:
        expect(page).to_have_url(re.compile(r"/Menu$"))