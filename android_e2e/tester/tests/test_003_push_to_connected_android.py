"""Targets the known "start over fresh" gap: an Android client that is
already running and connected with an empty local db should still pick up
pages the web client creates afterwards.

A failure here is a real finding, not a harness bug: the one-shot guard
that pulls everything from the server is burned even when it was skipped,
which is what the handoff lists as test #2's real target."""

from support import world
from support.android import logcat, ui


def test_connected_android_picks_up_pages_created_after_it_started(web_app, android):
    world.reset_world(web_app, android)

    android.fresh_start()
    if not ui.wait_text(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"the Android nav never became ready. On screen: {ui.current_texts()[:20]}"
        )

    world.seed_three_pages(web_app)

    for title in world.SEED_TITLES:
        if not ui.wait_text(title):
            raise AssertionError(
                f"Android was already connected when {title!r} was created and never "
                f"showed it. On screen: {ui.current_texts()[:20]}"
            )

    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"
