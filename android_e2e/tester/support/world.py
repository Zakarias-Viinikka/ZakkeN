"""A known clean world for the cross-client tests: a ResetWorld fired from the
web page. The server wipes its dataset, seeds three pages itself ("Grocery
list", "Work notes", "Ideas") and pushes TheWorldWasReset to every connected
client. The web client wipes its local data and reloads, keeping its saved
name, so it re-registers the same name and pulls the seeded pages; the page
does not land on /setup. Android is fresh-started first, so nothing the
previous module left in its WebView carries over.

reset_world runs between test modules and fresh-starts the app every time.
reset_world_under_live_android is for a test that needs the app running and
Connected right now: it never fresh-starts."""

import os
import re
import time

from support import speed
from support.client_db import read_titles
from support.db import query, wait_until_server_has_pages
from support.popup import clear_popup_log
from support.read_conn_state import wait_for_conn_state
from support.setup_page import bring_up_registered

SEED_TITLES = ["Grocery list", "Work notes", "Ideas"]
LETTERS_TABLE = "love_letters_from_clients"

# The web page reloads and re-registers after the reset push, which takes
# longer than the default budget.
RESET_RECOVERY_SECS = 15.0


def reset_world(web, android) -> None:
    """Fires ResetWorld from the web page with Android live, then waits for
    the seeded world: three server pages, the web client showing the seed
    titles and registered again, Android showing the seed titles.

    Android is fresh-started every time, so each module gets a cold WebView:
    no leftover focus, IME attachment or composition from the previous one.
    It costs an app start per module."""
    android.fresh_start()
    _fire_reset_the_world(web, android)


def reset_world_under_live_android(web, android) -> None:
    """Same as reset_world, but for tests that started the app themselves and
    need it running and Connected right now: never fresh-starts it. Exists as a
    separate name because test_000 forbids the reset_world( call in test files."""
    if not android.is_running():
        raise AssertionError("reset_world_under_live_android: the app is not running")
    state = android.conn_state()
    if state != "Connected":
        raise AssertionError(f"reset_world_under_live_android: the app is not Connected (state: {state})")
    _fire_reset_the_world(web, android)


def _fire_reset_the_world(web, android) -> None:
    _ensure_web_connected(web)
    resets_before = android.client_state().get("world_reset_count", 0)
    # A reload throws this away, so it proves the web client really wiped and reloaded.
    web.evaluate("window.__before_the_reset__ = true")
    _fire_reset_world(web)

    wait_until_web_reloaded(web)
    wait_until_android_handled_the_reset(android, resets_before)
    wait_until_server_has_pages(3, timeout_secs=RESET_RECOVERY_SECS)
    wait_until_web_shows_seed_titles(web)
    wait_for_conn_state(web, "Connected", timeout_secs=RESET_RECOVERY_SECS)
    android.wait_until_connected(RESET_RECOVERY_SECS)
    android.await_pages(present=SEED_TITLES)
    clear_popup_log(web)
    android.clear_logcat()


def wait_until_web_reloaded(web, timeout_secs: float = RESET_RECOVERY_SECS) -> None:
    deadline = time.time() + timeout_secs
    while time.time() < deadline:
        try:
            if web.evaluate("window.__before_the_reset__ !== true"):
                return
        except Exception:
            return  # context destroyed: the page is navigating, i.e. reloading
        time.sleep(0.1)
    raise AssertionError(
        "web never reloaded after ResetWorld: its TheWorldWasReset wipe probably failed "
        "(look for the popup 'world was reset, but wiping this client failed' and the [reset] console lines)"
    )


def wait_until_android_handled_the_reset(android, before: int, timeout_secs: float = RESET_RECOVERY_SECS) -> None:
    deadline = time.time() + timeout_secs
    seen = before
    while time.time() < deadline:
        seen = android.client_state().get("world_reset_count", 0)
        if seen > before:
            return
        time.sleep(0.2)
    raise AssertionError(f"Android never handled TheWorldWasReset (world_reset_count stayed {seen})")


def _ensure_web_connected(web) -> None:
    """The reset event is only handled once the web client is registered and
    its socket is up; on /setup it answers with a popup and the server is
    never told. Registers the client if needed, then waits for Connected.

    A previous test can leave the page on a page view (/MainContent/<id>);
    loading /Menu brings the app back to /Menu (registered) or, via
    SetupGuard, to /setup, which is what bring_up_registered expects. The
    bare base url is not enough: "/" is a route of its own (also Menu) and a
    registered client stays there instead of redirecting to /Menu."""
    if not re.search(r"/(setup|Menu)$", web.url):
        base = os.environ["WEB_APP_URL"].rstrip("/")
        web.goto(f"{base}/Menu")
        # The app boots its db and then routes; that can take longer than
        # the default 2 s timeout.
        web.wait_for_url(
            re.compile(r"/(setup|Menu)$"),
            timeout=int(RESET_RECOVERY_SECS * 1000),
        )
    bring_up_registered(web, int(os.environ["SERVER_PORT"]), "e2e_web")
    wait_for_conn_state(web, "Connected", timeout_secs=RESET_RECOVERY_SECS)


def _fire_reset_world(web) -> None:
    web.evaluate("window.dispatchEvent(new CustomEvent('reset_world'))")


def wait_until_web_shows_seed_titles(web, timeout_secs: float = RESET_RECOVERY_SECS) -> None:
    """read_titles can throw while the page is mid-reload ("Execution context
    was destroyed", or the event never answered because the handler was not
    registered yet), so a failed read counts as not-yet and the poll goes on."""
    deadline = time.time() + timeout_secs
    titles: list[str] = []
    last_error = None
    while time.time() < deadline:
        try:
            titles = read_titles(web)
            last_error = None
        except Exception as e:
            last_error = str(e)
            time.sleep(0.2)
            continue
        if all(t in titles for t in SEED_TITLES):
            return
        time.sleep(0.2)
    raise AssertionError(
        f"web titles never reached {SEED_TITLES}, last saw {titles}"
        + (f" (last read error: {last_error})" if last_error else "")
    )


def count_users() -> int:
    return query("SELECT COUNT(*) FROM registered_users")[0][0]


def wait_until_exactly_one_user(timeout_secs: float = None) -> None:
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    deadline = time.time() + timeout_secs
    while time.time() < deadline:
        if count_users() == 1:
            return
        time.sleep(0.1)
    raise AssertionError(
        f"registered_users holds {count_users()} rows after the web client re-registered, expected 1. "
        f"Rows: {query('SELECT * FROM registered_users')}"
    )


def count_letters() -> int:
    return query(f"SELECT COUNT(*) FROM {LETTERS_TABLE}")[0][0]


def wait_until_letters_settle(
    more_than: int = None,
    quiet_secs: float = 0.6,
    timeout_secs: float = None,
) -> int:
    """Waits until the letters table has gone quiet, and returns its count.
    With [more_than], it first polls until the count is above that value: a
    web edit's letter goes out only after the batcher's 500 ms debounce, which
    is longer than the quiet window, so a quiet-only check could see the
    before-count and return before the letter ever arrived."""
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
        elif (more_than is None or now > more_than) and time.time() - last_change >= quiet_secs:
            return now
    raise AssertionError(
        f"letters at the server did not settle within {timeout_secs}s "
        f"(last count {last}, required more than {more_than})"
    )