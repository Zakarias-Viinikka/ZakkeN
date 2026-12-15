"""A marker placed after a double tap goes where the caret was, not where the tap landed.

The special menu opens on a double tap over a block. The double tap is also two
touch taps on the WebView, so CodeMirror moves the caret to the tapped spot on
the first one. editor_host.html's double-tap guard is supposed to put the
selection back: it snapshots the selection before each pointer_down and, on the
second tap within the window, restores the first snapshot 150 ms later. The
special menu's Marker 1 button reads the caret live (ViewPage.caretForMarker ->
Cm.getSelection), so if the restore did not stick the marker lands on the
double-tap spot instead of the caret the user had in the block.

The live suite may not use `adb shell input tap`, so the taps are dispatched
into the window by the app's own `double_tap` debug command (two real touch
down/up pairs, small gap). `place_marker` is the same read the Marker 1 button
makes.

Two gaps: a normal one (~80 ms) and 260 ms, which is slower than the guard's
old 200 ms window but still inside Android's doubleTapTimeoutMillis (300 ms),
so Compose still opens the menu and the guard must still recognise the pair.
"""

from support.android.app import type_step


PRE_TAP_OFFSET = 2


def _body_blocks(android, page_id):
    return [b for b in android.blocks(page_id) if not b["is_title"]]


def _prepare_page(android):
    page_id = android.create_page("Double tap page")
    android.open_page(page_id)
    android.await_page_ready(page_id)
    result = android.run_steps([type_step("Milk", row=-1)], page_id)
    assert result["settled"], f"typing did not settle: {result}"
    blocks = _body_blocks(android, page_id)
    assert [b["text"] for b in blocks] == ["Milk"], f"page holds {[b['text'] for b in blocks]}"
    return page_id, blocks[0]["block_id"]


def _place_and_read_marker(android, page_id, block_id):
    android.place_marker(page_id, block_id, 1)
    state = android.marker_state(page_id)
    assert state["marker1"] is not None, f"no marker 1 was placed: {state}"
    assert state["marker1"]["block_id"] == block_id, f"marker 1 went to another block: {state}"
    return state["marker1"]["position"]


def _caret_stays_after_double_tap(android, page_id, block_id, gap_ms):
    """Caret at PRE_TAP_OFFSET, double tap elsewhere on the line, place marker 1.

    The tap point is 60% along the line, well past 'Milk' (4 chars), so a tap
    left to move the caret puts it at the end of the line instead.
    """
    android.focus_block(block_id, offset=PRE_TAP_OFFSET)
    before = _place_and_read_marker(android, page_id, block_id)
    assert before == PRE_TAP_OFFSET, (
        f"the caret should start at {PRE_TAP_OFFSET} in 'Milk', marker read {before}"
    )
    android.clear_markers(page_id)

    point = android.double_tap(block_id, gap_ms=gap_ms)
    print(f"### gap {gap_ms} ms, tapped at ({point['x']:.0f}, {point['y']:.0f})")

    after = _place_and_read_marker(android, page_id, block_id)
    assert after == PRE_TAP_OFFSET, (
        f"a {gap_ms} ms double tap moved the caret: marker 1 landed at {after}, "
        f"but the caret was at {PRE_TAP_OFFSET} before the double tap. "
        "The selection restore in the double-tap guard in editor_host.html did not take."
    )
    android.clear_markers(page_id)


def test_marker_after_double_tap_uses_the_caret_from_before_the_tap(clean_world):
    android = clean_world
    android.fresh_start()
    android.wait_until_connected()

    page_id, block_id = _prepare_page(android)

    print("### normal double tap")
    _caret_stays_after_double_tap(android, page_id, block_id, gap_ms=80)

    print("### slow double tap, inside doubleTapTimeoutMillis")
    _caret_stays_after_double_tap(android, page_id, block_id, gap_ms=260)

    android.go_back()