"""Port of complete_e2e's test_003_two_clients_after_wipe, with Android in
place of the second browser.

A wipe invalidates every client's drift version, so the Android client has
to be stopped before it, not after: a running client that sees the wipe
goes Lonewolf and stops syncing. The world is rebuilt from zero and a
freshly launched Android client must end up with the new seed pages."""

from support import world
from support.android import logcat, ui
from support.db import wait_until_server_has_pages
from support.narrate import say


def test_android_survives_a_wipe_and_reset_and_gets_the_new_pages(web_app, android):
    world.reset_world(web_app, android)

    android.fresh_start()
    if not ui.wait_text(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"the Android nav never became ready. On screen: {ui.current_texts()[:20]}"
        )

    say(web_app, "wiping the server while the Android client is running: it must stop first")
    world.reset_world(web_app, android)

    say(web_app, "starting Android again as a new user")
    android.fresh_start()
    if not ui.wait_text(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"the Android nav never became ready after the wipe. On screen: {ui.current_texts()[:20]}"
        )

    world.seed_three_pages(web_app)
    wait_until_server_has_pages(3)

    for title in world.SEED_TITLES:
        if not ui.wait_text(title):
            raise AssertionError(
                f"Android never showed {title!r} after the wipe and reset. "
                f"On screen: {ui.current_texts()[:20]}"
            )

    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"
