"""A letter and Enter, alternating, injected by the system, as fast as it goes.

Nothing in this test names a block for the letter to land in. The block is
focused once at the start, and after that the letter goes wherever the app has
put the caret — which is the thing the bug is about. The Enter is a real key
event, so it takes the app's own path: captured, queued, decided, replayed.

The injection is a single device-side shell, so the whole burst runs back to
back with no adb round trip between a letter and the Enter after it. An adb
round trip is 100-200 ms, which is slower than the gap being reproduced.

Expected: each round leaves "d" in one block and an empty block under it.
"""

from support.android import adb, logcat
from support.android.app import type_step

ROUNDS = 12
KEYCODE_ENTER = 66


def _echanges_tail(limit=80):
    lines = [l for l in logcat.dump().splitlines() if "E2EChanges" in l]
    return "\n".join(lines[-limit:]) or "(no E2EChanges lines)"


def test_letter_and_enter_alternating(web_app, clean_world):
    android = clean_world
    android.fresh_start()
    android.wait_until_connected()

    title = "AI spam"
    page_id = android.create_page(title)
    android.open_page(page_id)
    android.await_page_ready(page_id)

    body = next(b for b in android.blocks(page_id) if not b["is_title"])
    android.focus_block(body["block_id"], offset=0)

    burst = "; ".join(f"input text d; input keyevent {KEYCODE_ENTER}" for _ in range(ROUNDS))
    adb.shell(burst, timeout=30.0)

    # An empty step list still settles: it waits for the editor to have handled
    # everything and for the 500 ms debounce to fire on its own.
    result = android.run_steps([], page_id)
    context = f"result={result}\n--- E2EChanges tail ---\n{_echanges_tail()}"

    assert result["settled"], f"not settled. {context}"
    assert result["stale_drops"] == 0, f"stale drops. {context}"

    blocks = android.blocks(page_id)
    title_block = blocks[0]
    bodies = [b["text"] for b in blocks[1:]]

    assert title_block["text"] == title, f"the title got written to. {context}"
    assert bodies == ["d"] * ROUNDS + [""], f"produced {bodies!r}. {context}"

    state = android.editor_state(page_id)
    for row in state["rows"]:
        assert row["shadow"] == row["cm"] == row["mirror"], f"diverged: {row}. {context}"

    android.go_back()

    popups = logcat.popups()
    assert not popups, f"popups: {popups[:3]}. {context}"