"""Typing into the CM6 editor through the real input path.

The test opens a page, finds its body block through the command bus, tells
the app to focus that block's WebView, then types with `adb shell input
text`. That goes through the IME into CM6, out as a `changes` event, through
PageSession.onInput, the batcher, and into the mirror — the same path a
person's typing takes. The assertion reads the mirror back through the bus,
so it proves the edit reached the database, not just the screen.

This is the first device test of the editor since `computeDiff` was removed
and `getDiff` was called directly (2026-11-30). A failure here is a real
finding about the editor, not about the harness. If focus works but the
typed text never arrives, check `Cm.setSelection`/`focusKeepCaret` and the
`pendingFocus` ordering in EditableBlock."""

import time

from support import world
from support.android import adb, logcat, ui

# The batcher debounce is 500 ms. This budget is a poll ceiling for "did the
# text reach the mirror", not a wait; measured edits land in well under 2 s.
MIRROR_BUDGET_SECS = 6.0

# `focus_block` posts to the WebView's UI thread; the IME needs the view to
# actually hold focus before `input text` lands. Not measured, conservative.
FOCUS_SETTLE_SECS = 0.5


def _nav_ready():
    if not ui.wait_text(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"the Android nav never became ready. On screen: {ui.current_texts()[:20]}"
        )


def _open_page(title):
    ui.tap_text(title)
    deadline = time.time() + 5
    while time.time() < deadline:
        if not ui.text_present(ui.NEW_PAGE_BUTTON):
            return
        time.sleep(0.2)
    raise AssertionError(
        f"tapping {title!r} never left the nav. On screen: {ui.current_texts()[:20]}"
    )


def _body_block(android, page_id):
    blocks = android.blocks(page_id)
    bodies = [b for b in blocks if not b["is_title"]]
    if not bodies:
        raise AssertionError(f"the page has no body block: {blocks}")
    return bodies[0]


def _wait_for_block_text(android, page_id, block_id, wanted, budget=MIRROR_BUDGET_SECS):
    deadline = time.time() + budget
    last = None
    while time.time() < deadline:
        blocks = android.blocks(page_id)
        last = next((b for b in blocks if b["block_id"] == block_id), None)
        if last and last["text"] == wanted:
            return
        time.sleep(0.2)
    raise AssertionError(
        f"block {block_id} never held {wanted!r} in the mirror. Last read: {last}"
    )


def test_typing_reaches_the_mirror(web_app, android):
    world.reset_world(web_app, android)
    android.fresh_start()
    _nav_ready()

    ui.create_page("AI typing one")
    page_id = next(p["page_id"] for p in android.pages() if p["title"] == "AI typing one")

    _open_page("AI typing one")
    body = _body_block(android, page_id)

    android.focus_block(body["block_id"], offset=0)
    time.sleep(FOCUS_SETTLE_SECS)
    adb.shell('input text "hello"')

    _wait_for_block_text(android, page_id, body["block_id"], "hello")

    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"
