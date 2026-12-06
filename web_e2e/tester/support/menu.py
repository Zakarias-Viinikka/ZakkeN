"""Menu-page actions: the per-row controls that only exist there. Rows are
found by their title text, never by position."""

from playwright.sync_api import Page, expect

from support.timeouts import ms

ROW = "div.select_page_to_go_to"

# Both buttons on a menu row carry class="peek_button": the edit-title pen and
# the disable eye. The eye's svg is the only one drawn with a <circle>, so the
# selector says "the round-eyed button" rather than "the third child".
DISABLE_BUTTON = "button.peek_button:has(circle)"


def disable_page_by_title(page: Page, title: str) -> None:
    """Click the eye button on the row titled `title`, then wait for the row
    to leave the menu. A disabled page is filtered out of the menu, so the
    row disappearing is what proves the disable landed."""
    row = page.locator(ROW, has_text=title)
    expect(row).to_have_count(1, timeout=ms())
    row.locator(DISABLE_BUTTON).click()
    expect(page.locator(ROW, has_text=title)).to_have_count(0, timeout=ms())
