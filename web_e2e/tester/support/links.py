"""Inserting a `[[PageNav|page_id]]` link into the block the caret is in.

The link is the special menu's "link to existing page" entry: pick the
keyword, pick the page from the title list, and the app inserts the raw
syntax at the position it last heard the caret was. So the caret has to be
placed before the menu opens, the same way placing a marker needs it.
"""

from playwright.sync_api import Page, expect

from support.special_menu import MENU, TEXT_FIELD, open_special_menu, pick_keyword
from support.timeouts import ms


def insert_link_to_page(page: Page, title: str) -> None:
    open_special_menu(page)
    pick_keyword(page, "link to existing page")
    # The picker searches on every keystroke and starts with everything, but
    # typing the title keeps this from depending on what an empty query means.
    page.locator(TEXT_FIELD).fill(title)
    button = page.get_by_role("button", name=title, exact=True)
    expect(button).to_have_count(1, timeout=ms())
    button.click()
    expect(page.locator(MENU)).to_have_count(0, timeout=ms())
