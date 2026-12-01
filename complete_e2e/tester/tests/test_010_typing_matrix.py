"""Fast typing plus Enter, repeated, on the real web client.

Android corrupts this: type "hello" fast, press Enter, repeat, and some
blocks come back as "helol" or "hlloe" because Kotlin keeps a shadow of the
block text and pushes it back into CodeMirror while CodeMirror is already
ahead. Web keeps `content` as the single source of truth and only pushes
into CodeMirror when its actual text differs, so it may be immune. This
test is what answers that.

The keyboard events are real Chromium ones, so the path is: browser key ->
CodeMirror -> "changes" event -> wasm -> local db -> love letter. No app
hooks are involved beyond reading the text back."""

from playwright.sync_api import expect

from support import speed
from support.blocks import (
    BLOCKS,
    block_values,
    block_with_value,
    caret_to_end,
    open_page_from_menu,
    report_js_errors_on_failure,
    watch_js_errors,
)
from support.fresh_world import fresh_world_with_three_pages
from support.narrate import announce_result, say_both
from support.timeouts import ms

GROCERY = "Grocery list"
BLOCK_COUNT = 6
ROUNDS = 10
WORD = "hello"


def test_fast_typing_and_enter_keeps_every_block_exactly_the_word(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = stage.brave
        fresh_world_with_three_pages(stage)
        say_both(stage, "opening Grocery list")
        open_page_from_menu(brave, GROCERY, BLOCK_COUNT)

        say_both(stage, f"typing {WORD} then Enter, {ROUNDS} times, no pauses")
        caret_to_end(block_with_value(brave, "Milk"))
        for round_index in range(ROUNDS):
            brave.keyboard.type(WORD)
            brave.keyboard.press("Enter")
        speed.sleep(1.0)

        say_both(stage, "checking every block holds exactly the word")
        expect(brave.locator(BLOCKS)).to_have_count(BLOCK_COUNT + ROUNDS, timeout=ms())
        values = block_values(brave)
        seeds = {
            "Milk", "Eggs", "Bread", "Butter", "Coffee beans",
            "Finish the report by Friday", "Call the client back",
            "Review PR #42", "A notes app that syncs offline",
            "A drag-reorder UI without dependencies",
            "Grocery list", "Work notes", "Ideas",
        }
        typed = [v for v in values if v != ""]
        bad = [v for v in typed if v != WORD and v not in seeds]
        assert not bad, (
            f"typing produced blocks that are not exactly {WORD!r}: {bad}. "
            f"All blocks: {values}"
        )
        word_blocks = typed.count(WORD)
        assert word_blocks == ROUNDS, (
            f"expected {ROUNDS} blocks of {WORD!r}, found {word_blocks}. All blocks: {values}"
        )

    stage.close()
