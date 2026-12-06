"""Hand-speed typing across block boundaries.

test_003's matrix only drives 0-40 ms gaps. This is the same shape at a gap a
person types at, so a bug that only shows under burst and one that always shows
can be told apart: if 003 fails and this passes, it is a burst race.
"""

from support.android.app import key_step, type_step

HAND_GAP_MS = 150
ITERATIONS = 4


def test_hand_speed_typing_across_blocks(web_app, clean_world):
    android = clean_world
    android.fresh_start()
    android.wait_until_connected()

    page_id = android.create_page("AI hand speed")
    android.open_page(page_id)
    android.await_page_ready(page_id)

    steps = []
    for iteration in range(ITERATIONS):
        row = 1 + iteration
        steps.append(type_step("hello", gap_ms=HAND_GAP_MS, row=row))
        steps.append(key_step("Enter", row=row))

    result = android.run_steps(steps, page_id)
    context = f"gap={HAND_GAP_MS}ms result={result}"

    assert result["settled"], f"not settled. {context}"
    assert result["stale_drops"] == 0, f"stale drops. {context}"
    assert not result["unhandled_keys"], f"unhandled keys. {context}"

    bodies = [b["text"] for b in android.blocks(page_id) if not b["is_title"]]
    assert bodies == ["hello"] * ITERATIONS + [""], f"produced {bodies!r}. {context}"

    state = android.editor_state(page_id)
    for row in state["rows"]:
        assert row["shadow"] == row["cm"] == row["mirror"], f"diverged. {context}"
