"""The pen on a nav row: opens a prefilled Rename dialog, and renaming
through it updates the nav.

Compile-checked but not device-tested before 2026-11-30; this is the first
run. If both tests fail at `tap_content_desc` the pen's content-desc is
the thing to check, not the dialog."""

from support import world
from support.android import adb, logcat, ui
from support.popup import assert_no_error_popups


def _ready_or_die():
    if not ui.wait_text(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"the Android nav never became ready. On screen: {ui.current_texts()[:20]}"
        )


def test_pen_button_opens_prefilled_rename_dialog(web_app, android):
    world.reset_world(web_app, android)
    android.fresh_start()
    _ready_or_die()

    ui.create_page("AI pen one")

    ui.tap_content_desc("Rename AI pen one")

    if not ui.wait_text("Rename page"):
        raise AssertionError(
            f"the Rename dialog never opened. On screen: {ui.current_texts()[:20]}"
        )

    fields = ui.login_text_field()
    if not fields:
        raise AssertionError("the Rename dialog has no text field")
    prefilled = fields[0].get("text") or ""
    assert prefilled == "AI pen one", (
        f"the Rename dialog prefilled {prefilled!r}, expected 'AI pen one'"
    )

    ui.tap_text("Cancel")

    assert_no_error_popups(web_app)
    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"


def test_rename_through_pen_updates_nav(web_app, android):
    world.reset_world(web_app, android)
    android.fresh_start()
    _ready_or_die()

    ui.create_page("AI pen two")
    ui.tap_content_desc("Rename AI pen two")

    if not ui.wait_text("Rename page"):
        raise AssertionError(
            f"the Rename dialog never opened. On screen: {ui.current_texts()[:20]}"
        )
    fields = ui.login_text_field()
    if not fields:
        raise AssertionError("the Rename dialog has no text field")

    # Prefilled field, cursor at end (Compose OutlinedTextField default for a
    # newly focused prefilled value). MOVE_END is belt and braces; `%s` is the
    # space escape meant by `input text`.
    ui.tap(fields[0])
    adb.shell("input keyevent 123")  # KEYCODE_MOVE_END
    adb.shell('input text "%srenamed"')
    ui.tap_text("Rename")

    if not ui.wait_text("AI pen two renamed"):
        raise AssertionError(
            f"the nav never showed the new title. On screen: {ui.current_texts()[:20]}"
        )

    # The old title was an exact node before the rename. A plain substring
    # check would not help here (uiautomator matches exact text or desc), so
    # an exact hit after the rename means the old row is still there.
    if ui.text_present("AI pen two"):
        raise AssertionError(
            "the old title 'AI pen two' is still on screen after rename. "
            f"On screen: {ui.current_texts()[:20]}"
        )

    assert_no_error_popups(web_app)
    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"
