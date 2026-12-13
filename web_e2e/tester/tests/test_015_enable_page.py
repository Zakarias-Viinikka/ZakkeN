"""Hiding a page is a one-way trip unless something can un-hide it. This is
the round trip: Brave hides a seed page, Edge (which never opened it) sees it
leave its menu, then Brave enables it from the dev sidebar's Disabled Pages
list and Edge's menu shows it again.

The second client is the point. Both writes go through love letters, so a
client that only ever read its own db would pass this test while the letter
never left the machine.
"""

from urllib.parse import urlsplit

from playwright.sync_api import expect

from support.blocks import report_js_errors_on_failure, watch_js_errors

from support.db import wait_until_server_page_is_disabled, wait_until_server_page_is_enabled
from support.fresh_world import SEED_TITLES, fresh_world_with_three_pages
from support.menu import ROW, disable_page_by_title
from support.narrate import announce_result, say_both
from support.popup import assert_no_error_popups
from support.timeouts import ms

ENABLED_PAGE = SEED_TITLES[2]

# The row in the Disabled Pages list, and the eye that enables it again.
DISABLED_ROW = "div.disabled_pages_row"
ENABLE_BUTTON = "button.peek_button:has(circle)"

# A letter makes a round trip (client -> server -> other client -> db) before
# the other client's menu catches up, which is more than the default budget.
SYNC_MS = ms() * 3


def test_disabling_a_page_hides_it_on_the_other_client_and_enabling_brings_it_back(
    two_browser_stage,
):
    stage = two_browser_stage
    brave = stage.brave
    edge = stage.edge
    brave_errors = watch_js_errors(brave)
    edge_errors = watch_js_errors(edge)

    with announce_result(stage), report_js_errors_on_failure(brave_errors, edge_errors):
        say_both(stage, "Setup: three pages on both clients and on the server")
        fresh_world_with_three_pages(stage)

        say_both(stage, f"1/5: Brave hides '{ENABLED_PAGE}'")
        page_id = _find_page_id(brave, ENABLED_PAGE)
        disable_page_by_title(brave, ENABLED_PAGE)

        say_both(stage, "2/5: the server records the hide")
        wait_until_server_page_is_disabled(page_id, timeout_secs=SYNC_MS / 1000)

        say_both(stage, f"3/5: '{ENABLED_PAGE}' leaves Edge's menu")
        expect(edge.locator(ROW, has_text=ENABLED_PAGE)).to_have_count(0, timeout=SYNC_MS)
        expect(brave.locator(ROW, has_text=ENABLED_PAGE)).to_have_count(0, timeout=ms())

        say_both(stage, "4/5: Brave opens Disabled Pages from the dev sidebar and enables it")
        brave.goto(_origin(brave) + "/disabled_pages")
        row = brave.locator(DISABLED_ROW, has_text=ENABLED_PAGE)
        expect(row).to_have_count(1, timeout=SYNC_MS)
        row.locator(ENABLE_BUTTON).click()
        expect(brave.locator(DISABLED_ROW, has_text=ENABLED_PAGE)).to_have_count(
            0, timeout=SYNC_MS
        )
        wait_until_server_page_is_enabled(page_id, timeout_secs=SYNC_MS / 1000)

        say_both(stage, f"5/5: '{ENABLED_PAGE}' is back in Edge's menu")
        expect(edge.locator(ROW, has_text=ENABLED_PAGE)).to_have_count(1, timeout=SYNC_MS)

        assert_no_error_popups(brave)
        assert_no_error_popups(edge)
        assert not brave_errors and not edge_errors, (brave_errors, edge_errors)

    stage.close()


def _origin(page) -> str:
    """Scheme and host of the page's current url, so the test can reach
    another route without the fixture's url having to be passed around."""
    parts = urlsplit(page.url)
    return f"{parts.scheme}://{parts.netloc}"


def _find_page_id(page, title: str) -> str:
    """The page id behind a menu row, which the server-side watchers need.
    The row's link carries it: `/MainContent/<page_id>`."""
    from support.menu import ROW

    row = page.locator(ROW, has_text=title)
    expect(row).to_have_count(1, timeout=ms())
    href = row.locator("a").first.get_attribute("href")
    if not href or "/MainContent/" not in href:
        raise AssertionError(f"the row for {title!r} did not link to a page, href={href!r}")
    return href.rsplit("/MainContent/", 1)[1]