"""Handoff Test #1: web seeds three pages, a fresh Android client
receives all three over the real receive path.

This is the one path the docs say was verified on a phone, so a failure
here is a real regression, not missing functionality."""

from support import world
from support.android import logcat, ui
from support.popup import assert_no_error_popups


def test_fresh_android_shows_the_three_seeded_pages(web_app, android):
    world.reset_world(web_app, android)
    world.fresh_world_with_three_pages(web_app)

    android.fresh_start()

    for title in world.SEED_TITLES:
        if not ui.wait_text(title):
            raise AssertionError(
                f"the Android nav never showed {title!r} within the default wait. "
                f"On screen now: {ui.current_texts()[:20]}"
            )

    assert_no_error_popups(web_app)
    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"
