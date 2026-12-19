"""A known clean world for tests that need one: reset_world fired, the
server wipes and seeds its three pages, and both browsers wipe locally,
reload and pull the seed pages. Plus small server-side waits that watch
the db instead of sleeping."""

import os
import re
import time

from playwright.sync_api import expect

from support.client_db import read_titles
from support.db import query, wait_until_server_has_pages
from support.narrate import app_said, say_both
from support.popup import clear_popup_log
from support.test_events import reset_world
from support.timeouts import ms

SEED_TITLES = ["Grocery list", "Work notes", "Ideas"]
LETTERS_TABLE = "love_letters_from_clients"


def fresh_world_with_three_pages(stage) -> None:
    brave, edge = stage.brave, stage.edge

    say_both(stage, "Setup 1/2: clearing the world and reseeding three sample pages")
    # Send both clients to the menu first. A client left on /MainContent/<id>
    # from an earlier test would, after the reset reload, try to load a page
    # id that is gone ("get_single_col: no rows").
    for page in (brave, edge):
        if not page.url.rstrip("/").endswith("/Menu"):
            page.evaluate(
                "window.dispatchEvent(new CustomEvent('navigate', { detail: '/Menu' }))"
            )
        expect(page).to_have_url(re.compile(r"/Menu$"), timeout=ms())
    reset_world(brave)
    wait_until_server_has_pages(3)

    # The server pushes TheWorldWasReset to both clients; each wipes its
    # local tables and reloads, so the seed pages arrive a moment later.
    say_both(stage, "Setup 2/2: both browsers pull the three sample pages")
    wait_until_titles(brave, SEED_TITLES)
    wait_until_titles(edge, SEED_TITLES)
    wait_until_letters_settle()
    clear_popup_log(brave)
    clear_popup_log(edge)

    # A client left on a page from an earlier test is reloaded onto a route
    # whose page id is gone; send both to the menu so the next step starts
    # from the same place every time.
    for page in (brave, edge):
        if not page.url.rstrip("/").endswith("/Menu"):
            page.evaluate(
                "window.dispatchEvent(new CustomEvent('navigate', { detail: '/Menu' }))"
            )
        expect(page).to_have_url(re.compile(r"/Menu$"), timeout=ms())


def count_users() -> int:
    return query("SELECT COUNT(*) FROM registered_users")[0][0]


def wait_until_users_drop_below(before: int, timeout_secs: float = None) -> None:
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    deadline = time.time() + timeout_secs
    while time.time() < deadline:
        if count_users() < before:
            return
        time.sleep(0.1)
    raise AssertionError(
        f"registered_users still has {count_users()} rows after wipe_server (had {before})"
    )


def wait_until_titles(page, wanted: list[str], timeout_secs: float = None) -> None:
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    deadline = time.time() + timeout_secs
    titles: list[str] = []
    while time.time() < deadline:
        try:
            titles = read_titles(page)
        except Exception:
            # The page may be mid-reload; try again until the deadline.
            pass
        else:
            if all(t in titles for t in wanted):
                return
        time.sleep(0.2)
    raise AssertionError(f"titles never reached {wanted}, last saw {titles}")


def count_letters() -> int:
    return query(f"SELECT COUNT(*) FROM {LETTERS_TABLE}")[0][0]


def wait_for_new_letter(before: int, page=None, timeout_secs: float = None) -> int:
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    """Waits until the server holds more letters than `before`. Returns the
    new count, so the next edit can pass it as its own `before`."""
    deadline = time.time() + timeout_secs
    while time.time() < deadline:
        now = count_letters()
        if now > before:
            return now
        time.sleep(0.1)
    raise AssertionError(
        f"the server never received the edit (waited {timeout_secs:.0f}s).{app_said(page)}"
    )


def wait_until_letters_settle(quiet_secs: float = 0.6, timeout_secs: float = None) -> None:
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    """Seeding sends a burst of letters. Wait until the count stops moving
    so a test's own `before` count isn't polluted by the tail of the seed."""
    deadline = time.time() + timeout_secs
    last = count_letters()
    last_change = time.time()
    while time.time() < deadline:
        time.sleep(0.1)
        now = count_letters()
        if now != last:
            last = now
            last_change = time.time()
        elif time.time() - last_change >= quiet_secs:
            return
    raise AssertionError(f"letters at the server kept growing for {timeout_secs}s after seeding")