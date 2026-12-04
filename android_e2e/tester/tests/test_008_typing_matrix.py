"""Fast typing through the in-app step runner, swept across character gaps.

STATUS 2026-12-01: PASSES, across all six gaps. It was written while the
fast-typing corruption was live and it caught it; the fix is web's page
input queue, see `docs/typing_corruption.md` at the repo root. A failure
here means that fix regressed, which is what this test is for.

One broadcast carries a whole script: type "hello" with a given gap between
code points, press Enter, repeat. Every iteration lands in a new block, so
one page and one run cover all iterations. The gap sweep matters because the
race window is near a frame (about 16 ms): a single spacing either never
shows it or shows it always.

This is the deterministic counterpart of test_007 (real IME). A failure here
means the app corrupted text it was told to type, with no harness timing
involved beyond the requested gap.
"""

from support import world
from support.android import logcat, ui
from support.android.app import key_step, type_step

GAPS_MS = [0, 3, 8, 16, 24, 40]
ITERATIONS = 10


def _nav_ready():
    if not ui.wait_text(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"the Android nav never became ready. On screen: {ui.current_texts()[:20]}"
        )


def _open_page(title):
    ui.tap_text(title)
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


def _echanges_tail(limit=80):
    """The editor's own account of events and pushes, for failure output."""
    lines = [l for l in logcat.dump().splitlines() if "E2EChanges" in l]
    return "\n".join(lines[-limit:]) or "(no E2EChanges lines)"


def test_fast_typing_keeps_text_intact(web_app, android):
    world.reset_world(web_app, android)
    android.fresh_start()
    _nav_ready()

    for gap in GAPS_MS:
        title = f"AI matrix {gap}"
        ui.create_page(title)
        page_id = next(p["page_id"] for p in android.pages() if p["title"] == title)
        _open_page(title)
        android.await_page_ready(page_id)

        steps = []
        for iteration in range(ITERATIONS):
            row = 1 + iteration
            steps.append(type_step("hello", gap_ms=gap, row=row))
            steps.append(key_step("Enter", row=row))

        result = android.run_steps(steps, page_id)
        context = (
            f"gap={gap}ms result={result}\n--- E2EChanges tail ---\n{_echanges_tail()}"
        )

        assert result["settled"], f"the page never settled after the run. {context}"
        assert result["stale_drops"] == 0, (
            f"the editor dropped a change as stale, which loses typed text. {context}"
        )
        assert not result["unhandled_keys"], (
            f"CM6 did not route some keys through the app. {context}"
        )

        bodies = [b["text"] for b in android.blocks(page_id) if not b["is_title"]]
        expected = ["hello"] * ITERATIONS + [""]
        assert bodies == expected, f"gap={gap}ms produced {bodies!r}. {context}"

        state = android.editor_state(page_id)
        for row in state["rows"]:
            assert row["shadow"] == row["cm"] == row["mirror"], (
                f"block {row['block_id']} diverged between Kotlin shadow, CM6 and "
                f"the mirror. gap={gap}ms row={row}\n{context}"
            )
        assert state["stale_drops"] == 0, context

        _leave_page(android, page_id)

    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"
