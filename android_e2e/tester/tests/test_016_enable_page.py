"""Hiding a page is one-way unless something un-hides it, and on Android the
only place that can happen is the dev-only Disabled Pages screen.

The round trip is asserted end to end through the server: the phone hides a
page, the web client loses it from its menu, the phone enables it from the
Disabled Pages list, and the web client gets it back. The web client is the
second observer, so a write that only ever reached the phone's own tables
would fail this test.
"""

import time

from playwright.sync_api import expect

from support import world
from support.db import query
from support.narrate import say

HIDDEN_TITLE = world.SEED_TITLES[2]

# A letter has to reach the server and be applied by the other client before
# the menu catches up, which is more than the default budget covers.
SYNC_SECS = 10.0


def test_disabling_a_page_hides_it_everywhere_and_enabling_brings_it_back(
    web_app, clean_world
):
    android = clean_world

    say(web_app, "Setup: three sample pages, both clients connected")
    android.fresh_start()
    android.wait_until_connected()
    world.seed_three_pages(web_app)
    android.await_pages(present=world.SEED_TITLES)

    pages = android.pages()
    page_id = next(p["page_id"] for p in pages if p["title"] == HIDDEN_TITLE)

    print("### PHASE disable")
    say(web_app, f"Phase disable: the phone hides '{HIDDEN_TITLE}'")
    android.disable_page(page_id)
    wait_until_server_page_is_disabled(page_id)

    print("### PHASE disabled_on_both")
    say(web_app, "Phase disabled_on_both: the page is off both menus")
    android.await_pages(absent=[HIDDEN_TITLE])
    expect(web_app.locator("button.title_button", has_text=HIDDEN_TITLE)).to_have_count(
        0, timeout=int(SYNC_SECS * 1000)
    )

    main_menu, other = android.disabled_pages()
    listed = [row["title"] for row in main_menu + other]
    assert HIDDEN_TITLE in listed, (
        f"the Disabled Pages list does not hold '{HIDDEN_TITLE}'; it shows {listed}"
    )
    assert HIDDEN_TITLE in [row["title"] for row in main_menu], (
        "the hidden page belongs in the main-menu box; the other box holds only "
        f"pages that are not main-menu pages. main_menu={main_menu}, other={other}"
    )

    print("### PHASE enable")
    say(web_app, f"Phase enable: the phone enables it from the Disabled Pages list")
    android.enable_page(page_id)
    wait_until_server_page_is_enabled(page_id)

    print("### PHASE enabled_on_both")
    say(web_app, "Phase enabled_on_both: the page is back on both menus")
    android.await_pages(present=[HIDDEN_TITLE])
    expect(web_app.locator("button.title_button", has_text=HIDDEN_TITLE)).to_have_count(
        1, timeout=int(SYNC_SECS * 1000)
    )

    main_menu, other = android.disabled_pages()
    assert HIDDEN_TITLE not in [row["title"] for row in main_menu + other], (
        "the page is enabled but is still on the Disabled Pages list: "
        f"main_menu={main_menu}, other={other}"
    )


def wait_until_server_page_is_disabled(page_id: str, timeout_secs: float = SYNC_SECS) -> None:
    wait_until_server_page_flag(page_id, "true", timeout_secs)


def wait_until_server_page_is_enabled(page_id: str, timeout_secs: float = SYNC_SECS) -> None:
    wait_until_server_page_flag(page_id, "false", timeout_secs)


def wait_until_server_page_flag(page_id: str, wanted: str, timeout_secs: float) -> None:
    """The client writes its tables first and sends the letter afterwards, so
    the server's row is what proves the write left the phone."""
    deadline = time.time() + timeout_secs
    seen = "missing"
    while time.time() < deadline:
        rows = query("SELECT page_is_disabled FROM pages WHERE page_id = ?", (page_id,))
        if rows:
            seen = rows[0][0]
            if seen == wanted:
                return
        time.sleep(0.1)
    raise AssertionError(
        f"the server still has page_is_disabled = {seen!r} for {page_id}, wanted {wanted!r}"
    )
