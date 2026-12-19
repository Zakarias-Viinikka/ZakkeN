"""Fire-and-forget window events that the app exposes for the tester.
None of these wait for anything; they just dispatch and return."""

from playwright.sync_api import Page


def wipe_server(page: Page) -> None:
    page.evaluate("window.dispatchEvent(new CustomEvent('wipe_server'))")


def reset_everything(page: Page) -> None:
    page.evaluate("window.dispatchEvent(new CustomEvent('reset_everything'))")


def reset_world(page: Page) -> None:
    page.evaluate("window.dispatchEvent(new CustomEvent('reset_world'))")


def insert_three_pages(page: Page) -> None:
    page.evaluate("window.dispatchEvent(new CustomEvent('insert_three_pages'))")

def enter_lonewolf(page):
    """Same action as the dev-sidebar deliberate-lonewolf button."""
    page.evaluate("window.dispatchEvent(new CustomEvent('enter_lonewolf'))")


def reset_to_version_0(page) -> None:
    """Drops every local table, rebuilds the web schema version0 shape and
    seeds three pages in the old blob shape: two active, one disabled. Then
    reloads. The reload runs the migration chain, so the db lands on the
    current version with those three pages converted."""
    page.evaluate("window.dispatchEvent(new CustomEvent('reset_to_version_0'))")


def wipe_server_and_adopt_me(page) -> None:
    """Pushes this client's whole dataset up onto a wiped server: every
    page as a CreateNewPage letter, plus a DisablePage letter for each
    disabled one. Does not reload, so the caller decides when the
    bootstrap pull starts."""
    page.evaluate(
        "window.dispatchEvent(new CustomEvent('wipe_server_and_adopt_me'))"
    )


def set_delayed_connected(page) -> None:
    """Makes the app reach `Connected` 500ms after login finishes, instead of
    before the reconnect handler runs. Stored in localStorage, so it survives
    the reload a test does; the app reads the key in
    main_for_login_and_registration.rs."""
    page.evaluate("localStorage.setItem('repro_delayed_connected', 'true')")


def clear_stored_drift_version(page) -> None:
    """Deletes the client's stored drift_version. Does not reload; the
    next login happens with no stored drift version."""
    page.evaluate("window.dispatchEvent(new CustomEvent('clear_stored_drift_version'))")
