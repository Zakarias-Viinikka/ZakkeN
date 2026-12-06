"""Driving the two text markers: place them from the special menu, then use
the marker menu's selection actions.

The special menu is opened with Ctrl+E, which the app listens for on the
window. Placing a marker closes the menu and puts the caret back where it was,
so reaching the other end of the span is just moving the caret and opening the
menu again. The marker menu itself is one click further in: it only appears
once both markers exist.
"""

from playwright.sync_api import Page, expect

from support.special_menu import MENU, open_special_menu as open_the_special_menu
from support.timeouts import ms

WIDGET = "#marker_widget"
MARKER_MENU = "#marker_menu"


def open_special_menu(page: Page) -> None:
    """Ctrl+E, then check the marker row is there. The keyword list shows
    every entry at load, so nothing has to be typed."""
    open_the_special_menu(page)
    expect(page.locator(WIDGET)).to_be_visible(timeout=ms())


def place_marker(page: Page, option: int) -> None:
    """Click "Marker N". The app closes the menu and puts the caret back."""
    page.get_by_role("button", name=f"Marker {option}", exact=True).click()
    expect(page.locator(MENU)).to_have_count(0, timeout=ms())


def open_marker_menu(page: Page) -> None:
    """The way into the selection actions. Only there once both markers exist."""
    open_special_menu(page)
    page.get_by_role("button", name="Marker Menu", exact=True).click()
    expect(page.locator(MARKER_MENU)).to_be_visible(timeout=ms())


def click_marker_action(page: Page, label: str) -> None:
    page.get_by_role("button", name=label, exact=True).click()


def grant_clipboard(page: Page) -> None:
    """Reading the clipboard back is how a copy test proves the text arrived.
    Chromium refuses navigator.clipboard.readText without these."""
    page.context.grant_permissions(["clipboard-read", "clipboard-write"])


def read_clipboard(page: Page) -> str:
    return page.evaluate("navigator.clipboard.readText()")
