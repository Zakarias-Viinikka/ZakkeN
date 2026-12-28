"""Holding or dragging a page must not raise the keyboard; only a click does.

"A click is a click; if not click, don't click." A touch on a block that stays
down (a hold) or slides (a drag / scroll) is not a click and must leave the
in-app keyboard alone. A quick tap on a block raises it; tapping the same block
again leaves it up; tapping outside every block closes it. The keyboard's state is
read with the `keyboard_up` debug command (ReceivingInput.isVisible).
"""
import time

from support.android import logcat
from support.android.app import key_step, type_step


def _keyboard_up(android):
    return bool(android.cmd("keyboard_up").get("up"))


def _await_keyboard(android, want, timeout_secs=2.0):
    deadline = time.time() + timeout_secs
    seen = _keyboard_up(android)
    while time.time() < deadline and seen != want:
        time.sleep(0.05)
        seen = _keyboard_up(android)
    return seen


def _prepare(android):
    page_id = android.create_page("Keyboard page")
    android.open_page(page_id)
    android.await_page_ready(page_id)
    result = android.run_steps(
        [
            type_step("first block", row=-1),
            key_step("Enter", row=-1),
            type_step("second block", row=-1),
            key_step("Enter", row=-1),
            type_step("third block", row=-1),
        ],
        page_id,
    )
    assert result["settled"], f"typing did not settle: {result}"
    blocks = [b for b in android.blocks(page_id) if not b["is_title"]]
    assert len(blocks) >= 3, f"blocks: {blocks}"
    return page_id, blocks


def test_hold_and_drag_do_not_raise_the_keyboard(clean_world):
    android = clean_world
    android.require("tap", "hold", "drag", "receiving_input", "keyboard_up")
    page_id, blocks = _prepare(android)
    block_id = blocks[0]["block_id"]

    # Baseline: keyboard down.
    android.receiving_input()
    assert _await_keyboard(android, False, 1.5) is False, "the keyboard should be down after the reset"

    # A quick tap on a block is a click: the keyboard comes up.
    android.tap(block_id, fraction=0.4)
    assert _await_keyboard(android, True, 2.0) is True, "a quick tap on a block did not raise the keyboard"

    # Tapping the same block again keeps it up (does not close it).
    android.tap(block_id, fraction=0.4)
    assert _keyboard_up(android) is True, "a tap on the same block lowered the keyboard"

    # Reset: keyboard down.
    android.receiving_input()
    assert _await_keyboard(android, False, 1.5) is False, "the keyboard should be down after the reset"

    # A hold is not a click: the keyboard must stay down.
    android.hold(block_id, fraction=0.4, hold_ms=1200)
    assert _keyboard_up(android) is False, "holding a block raised the keyboard"

    # A drag is not a click: the keyboard must stay down.
    android.drag(block_id, fraction=0.4, dy=-500, duration_ms=800)
    assert _keyboard_up(android) is False, "dragging the page raised the keyboard"

    # With the keyboard up, a drag leaves it up.
    android.tap(block_id, fraction=0.4)
    assert _await_keyboard(android, True, 2.0) is True, "tap should raise the keyboard"
    android.drag(block_id, fraction=0.4, dy=-300, duration_ms=600)
    assert _keyboard_up(android) is True, "a drag lowered the keyboard while it was up"

    assert not logcat.popups(), f"popups: {logcat.popups()[:3]}"