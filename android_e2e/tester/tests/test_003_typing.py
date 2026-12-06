"""Merged typing module: matrix phase first, then type_in_editor phase."""

from support import world
from support.android import adb, logcat
from support.android.app import key_step, type_step

GAPS_MS = [0, 3, 8, 16, 24, 40]
ITERATIONS = 10
ROUNDS = 5


def _echanges_tail(limit=80):
    lines = [l for l in logcat.dump().splitlines() if "E2EChanges" in l]
    return "\n".join(lines[-limit:]) or "(no E2EChanges lines)"


def test_typing_merged_phases(web_app, clean_world):
    android = clean_world

    # Phase 1: typing_matrix (old 008)
    print("### PHASE typing_matrix")
    android.fresh_start()
    android.wait_until_connected()

    for gap in GAPS_MS:
        title = f"AI matrix {gap}"
        page_id = android.create_page(title)
        android.open_page(page_id)
        android.await_page_ready(page_id)

        steps = []
        for iteration in range(ITERATIONS):
            row = 1 + iteration
            steps.append(type_step("hello", gap_ms=gap, row=row))
            steps.append(key_step("Enter", row=row))

        result = android.run_steps(steps, page_id)
        context = f"gap={gap}ms result={result}\n--- E2EChanges tail ---\n{_echanges_tail()}"

        assert result["settled"], f"not settled. {context}"
        assert result["stale_drops"] == 0, f"stale drops. {context}"
        assert not result["unhandled_keys"], f"unhandled keys. {context}"

        bodies = [b["text"] for b in android.blocks(page_id) if not b["is_title"]]
        expected = ["hello"] * ITERATIONS + [""]
        assert bodies == expected, f"gap={gap}ms produced {bodies!r}. {context}"

        state = android.editor_state(page_id)
        for row in state["rows"]:
            assert row["shadow"] == row["cm"] == row["mirror"], f"diverged gap={gap}ms. {context}"

        android.go_back()

    # Phase 2: type_in_editor (old 007)
    print("### PHASE type_in_editor")
    for round_index in range(ROUNDS):
        title = f"AI typing {round_index}"
        page_id = android.create_page(title)
        android.open_page(page_id)
        android.await_page_ready(page_id)

        blocks = android.blocks(page_id)
        bodies = [b for b in blocks if not b["is_title"]]
        assert bodies, f"no body block: {blocks}"
        body = bodies[0]

        android.focus_block(body["block_id"], offset=0)
        adb.shell('input text "hello"')

        android.await_block_text(page_id, body["block_id"], "hello")

        state = android.editor_state(page_id)
        assert state["stale_drops"] == 0, f"round {round_index}: dropped change as stale: {state}"
        for row in state["rows"]:
            assert row["shadow"] == row["cm"] == row["mirror"], f"round {round_index} diverged: {row}"

        android.go_back()

    assert not logcat.popups(), f"popups: {logcat.popups()[:3]}"
