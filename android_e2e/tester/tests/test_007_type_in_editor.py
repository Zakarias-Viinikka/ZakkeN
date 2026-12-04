"""Typing into the CM6 editor through the real input path.

The test opens a page, finds its body block through the command bus, tells
the app to focus that block's WebView, then types with `adb shell input
text`. That goes through the IME into CM6, out as a `changes` event, through
PageSession.onInput, the batcher, and into the mirror - the same path a
person's typing takes.

This is the real-keyboard counterpart of test_008's step-list runs. It has
no settle sleep: `focus_block` answers only once the view and CM6 really
hold focus, and `await_block_text` polls in-app. A failure here is a real
finding about the editor, not about the harness.

The loop matters: fast typing lands `helol` or `hlloe` in the mirror roughly
one run in two, so a single iteration misses it half the time.

STATUS 2026-12-01: the typing half is fixed and passes when it gets that
far — the `E2EChanges` log reads `h`, `he`, `hel`, `hello` with the editor
winning the canary. It currently fails before reaching the editor, at
`ui.create_page`, because that goes through `uiautomator` and the tap lands
on the nav row's context menu instead of the button. That is the harness,
not this test; see `android_app/docs/MISSING_AND_STALE.md`."""

from support import world
from support.android import adb, logcat, ui

ROUNDS = 15


def _nav_ready():
    if not ui.wait_text(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"the Android nav never became ready. On screen: {ui.current_texts()[:20]}"
        )


def _open_page(title):
    ui.tap_text(title)
    # The nav is gone once the page opens; the page itself is a blank editor.
    if ui.text_present(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"tapping {title!r} never left the nav. On screen: {ui.current_texts()[:20]}"
        )


def _leave_page(android, page_id):
    android.await_page_ready(page_id)
    ui.tap_text("←")
    if not ui.wait_text(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"leaving the page never reached the nav. On screen: {ui.current_texts()[:20]}"
        )


def _body_block(android, page_id):
    blocks = android.blocks(page_id)
    bodies = [b for b in blocks if not b["is_title"]]
    if not bodies:
        raise AssertionError(f"the page has no body block: {blocks}")
    return bodies[0]


def test_typing_reaches_the_mirror(web_app, android):
    world.reset_world(web_app, android)
    android.fresh_start()
    _nav_ready()

    for round_index in range(ROUNDS):
        title = f"AI typing {round_index}"
        ui.create_page(title)
        page_id = next(p["page_id"] for p in android.pages() if p["title"] == title)

        _open_page(title)
        android.await_page_ready(page_id)
        body = _body_block(android, page_id)

        android.focus_block(body["block_id"], offset=0)
        adb.shell('input text "hello"')

        android.await_block_text(page_id, body["block_id"], "hello")

        state = android.editor_state(page_id)
        assert state["stale_drops"] == 0, (
            f"round {round_index}: the editor dropped a change as stale, which loses "
            f"typed text. State: {state}"
        )
        for row in state["rows"]:
            assert row["shadow"] == row["cm"] == row["mirror"], (
                f"round {round_index}: block {row['block_id']} diverged between "
                f"Kotlin shadow, CM6 and the mirror: {row}"
            )

        _leave_page(android, page_id)

    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"