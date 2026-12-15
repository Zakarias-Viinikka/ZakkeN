"""A marker placed after a double tap goes where the caret was, not where the tap landed.

The special menu opens on a double tap over a block. The double tap is also two
touch taps on the WebView, so CodeMirror's native caret placement moves the caret
to the tapped spot. editor_host.html's double-tap guard is supposed to put the
selection back: it snapshots the selection before each pointer_down and, on the
second tap within the window, restores the first snapshot 150 ms later. The
special menu's Marker 1 button reads the caret live (ViewPage.caretForMarker ->
Cm.getSelection) when it is pressed, so if the restore did not stick the marker
lands on the double-tap spot instead of the caret the user had in the block.

The flow is the user's, done the way a finger does it. The live suite may not
inject taps from adb, so the app dispatches real touch down/up pairs into its
own window: `tap` and `double_tap` at a fraction along the block's text, and
`press_menu_button` at the on-screen box of the special menu's real Marker 1
button, so the button's own onClick runs (no bus shortcut around the menu).

The flow: tap the block where the caret should go, double tap elsewhere (in the
same block, or in the next block), press Marker 1, read where the marker landed.
"""

from support.android.app import key_step, type_step

BLOCK_TEXT = "Milk"
NEXT_BLOCK_TEXT = "Eggs"


def _body_blocks(android, page_id):
    return [b for b in android.blocks(page_id) if not b["is_title"]]


def _prepare_page(android):
    page_id = android.create_page("Double tap page")
    android.open_page(page_id)
    android.await_page_ready(page_id)
    result = android.run_steps(
        [
            type_step(BLOCK_TEXT, row=-1),
            key_step("Enter", row=-1),
            type_step(NEXT_BLOCK_TEXT, row=-1),
        ],
        page_id,
    )
    assert result["settled"], f"typing did not settle: {result}"
    blocks = _body_blocks(android, page_id)
    assert [b["text"] for b in blocks] == [BLOCK_TEXT, NEXT_BLOCK_TEXT], (
        f"page holds {[b['text'] for b in blocks]}"
    )
    return page_id, blocks[0]["block_id"], blocks[1]["block_id"]


def _caret_survives_double_tap_elsewhere(
    android, page_id, block_id, gap_ms, hold_ms=100, double_tap_block_id=None
):
    """Tap at 20% of the line, double tap at 95%, press the real Marker 1.

    For "Milk": the tap at 20% puts the caret inside the word (around offset
    0-2); the double tap at 95% is the end of the word (offset 4). Different
    spots, so the test can tell whether the double tap moved the caret. The
    double tap lands in `double_tap_block_id` when given, so the tap and the
    double tap are in different blocks.
    """
    android.clear_markers(page_id)

    tap = android.tap(block_id, fraction=0.2)
    selection = tap["selection"]
    assert selection is not None, f"the tap got no selection read: {tap}"
    expected = min(selection)
    print(f"### tap at ({tap['x']:.0f}, {tap['y']:.0f}), caret {expected}")
    assert 0 <= expected < len(BLOCK_TEXT), (
        f"the tap should put the caret inside {BLOCK_TEXT!r}, got {selection}"
    )

    double = android.double_tap(
        double_tap_block_id or block_id, fraction=0.95, gap_ms=gap_ms, hold_ms=hold_ms
    )
    print(
        f"### {gap_ms} ms double tap (hold {hold_ms} ms) at ({double['x']:.0f}, {double['y']:.0f}), "
        f"selection after it {double['selection']}"
    )

    android.press_menu_button("Marker 1")

    state = android.marker_state(page_id)
    marker1 = state["marker1"]
    assert marker1 is not None, f"pressing Marker 1 placed no marker: {state}"
    assert marker1["block_id"] == block_id, f"marker 1 went to another block: {state}"
    after = marker1["position"]
    assert after == expected, (
        f"a {gap_ms} ms double tap moved the caret: marker 1 landed at {after}, "
        f"but the caret was at {expected} before the double tap "
        f"(selection right after the double tap read {double['selection']}). "
        "The selection restore in the double-tap guard in editor_host.html did not take."
    )
    android.clear_markers(page_id)


def test_marker_after_double_tap_uses_the_caret_from_before_the_tap(clean_world):
    android = clean_world
    android.fresh_start()
    android.wait_until_connected()

    page_id, block_id, other_block_id = _prepare_page(android)

    print("### normal double tap")
    _caret_survives_double_tap_elsewhere(android, page_id, block_id, gap_ms=80)

    print("### finger-speed double tap")
    _caret_survives_double_tap_elsewhere(android, page_id, block_id, gap_ms=120)

    print("### double tap in the next block")
    _caret_survives_double_tap_elsewhere(
        android, page_id, block_id, gap_ms=80, double_tap_block_id=other_block_id
    )

    android.go_back()
