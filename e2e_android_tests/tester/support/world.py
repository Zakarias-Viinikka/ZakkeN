"""A known clean world for the cross-client tests: server wiped, web client
re-registered, seed pages in place (when the test wants them).

The Android side has to be stopped BEFORE the server is wiped. A connected
Android client that sees the wipe goes Lonewolf and stops syncing, which
would contaminate every later step, so the ordering is part of the API
rather than a comment."""

import os
import re
import time

from support import speed
from support.client_db import read_titles
from support.db import query, wait_until_server_has_pages
from support.narrate import say
from support.popup import clear_popup_log
from support.setup_page import bring_up_registered
from support.test_events import insert_three_pages, reset_everything, wipe_server

SEED_TITLES = ["Grocery list", "Work notes", "Ideas"]
LETTERS_TABLE = "love_letters_from_clients"

# A wipe deletes every registered user, so the drop is observed on the
# very next poll. Uses the project default of 2 s.
USERS_DROP_TIMEOUT_SECS = 2.0


def reset_world(web, android) -> None:
    """Stops the Android app, wipes the server, re-registers the web
    client. After this the world has zero pages and exactly one user."""
    android.stop()
    users_before = count_users()
    wipe_server(web)
    if users_before > 0:
        wait_until_users_drop_below(users_before)
    reset_everything(web)
    from support.timeouts import ms
    web.wait_for_url(re.compile(r"/setup$"), timeout=ms())
    bring_up_registered(web, int(os.environ["SERVER_PORT"]), "e2e_web")
    # /Menu is reached from local state the moment register is sent, so the
    # server row can be a moment behind. Every caller assumes the web user
    # already exists, so wait for it here rather than in each test.
    wait_until_exactly_one_user()
    clear_popup_log(web)


def seed_three_pages(web) -> None:
    insert_three_pages(web)
    wait_until_server_has_pages(3)
    wait_until_letters_settle()


def fresh_world_with_three_pages(web) -> None:
    """Caller is responsible for having stopped the Android app first (or
    never starting it). This is reset_world + seed pages."""
    say(web, "Setup 1/3: creating the three sample pages")
    seed_three_pages(web)
    say(web, "Setup 2/3: waiting for the seed letters to settle")
    wait_until_letters_settle()
    say(web, "Setup 3/3: ready, three sample pages on the server")


def count_users() -> int:
    return query("SELECT COUNT(*) FROM registered_users")[0][0]


def wait_until_exactly_one_user(timeout_secs: float = None) -> None:
    """The web client is the only user after a reset. Waits for its server
    row, which lands just after /Menu."""
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    deadline = time.time() + timeout_secs
    while time.time() < deadline:
        if count_users() == 1:
            return
        time.sleep(0.1)
    raise AssertionError(
        f"registered_users holds {count_users()} rows after registering the web client, expected 1. "
        f"Rows: {query('SELECT * FROM registered_users')}"
    )


def wait_until_users_drop_below(before: int, timeout_secs: float = USERS_DROP_TIMEOUT_SECS) -> None:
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
        timeout_secs = speed.budget(default_secs())
    deadline = time.time() + timeout_secs
    titles: list[str] = []
    while time.time() < deadline:
        titles = read_titles(page)
        if all(t in titles for t in wanted):
            return
        time.sleep(0.2)
    raise AssertionError(f"titles never reached {wanted}, last saw {titles}")


def count_letters() -> int:
    return query(f"SELECT COUNT(*) FROM {LETTERS_TABLE}")[0][0]


def wait_until_letters_settle(quiet_secs: float = 0.6, timeout_secs: float = None) -> None:
    """Seeding sends a burst of letters. Wait until the count stops moving
    so a test's own `before` count isn't polluted by the tail of the seed.
    The budget is quiet_secs plus a little, so the guard is "did it ever go
    quiet", not "did it go quiet within one poll"."""
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = quiet_secs + speed.budget(default_secs())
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
