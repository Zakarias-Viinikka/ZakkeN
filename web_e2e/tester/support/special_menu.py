"""Opening the special menu and picking one of its plain keyword entries.

The menu is a centred panel opened with Ctrl+E. It opens showing every
keyword above the text field, so an entry can be clicked without typing
anything. One entry is not a button: "marker" renders as a widget with its
own buttons, and lives in support/markers.py.
"""

from playwright.sync_api import Page, expect

from support.timeouts import ms

MENU = "#menu_container"
TEXT_FIELD = "#special_menu_text_field"


def open_special_menu(page: Page) -> None:
    page.keyboard.press("Control+e")
    expect(page.locator(MENU)).to_be_visible(timeout=ms())


def pick_keyword(page: Page, keyword: str) -> None:
    """Click a plain keyword entry. The field is focused on open, so this is
    only valid straight after open_special_menu."""
    button = page.get_by_role("button", name=keyword, exact=True)
    expect(button).to_have_count(1, timeout=ms())
    button.click()
