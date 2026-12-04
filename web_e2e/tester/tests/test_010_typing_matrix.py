"""Fast typing plus Enter, repeated, on the real web client.

The keyboard events are real Chromium ones, so the path is: browser key ->
window capture -> the page input queue -> the executor -> CodeMirror, and
then "changes" -> wasm -> local db -> love letter. No app hooks are involved
beyond reading the text back.

This test is the regression test for the fast-typing corruption that the
page input queue fixed. What it expects is the block list in
docs/typing_corruption.md: the first "hello" appends to "Milk" because that
is where the caret is, and each later one lands in the empty block its
predecessor's Enter left behind."""

from collections import Counter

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

        say_both(stage, "checking the page holds exactly the expected blocks")
        expect(brave.locator(BLOCKS)).to_have_count(BLOCK_COUNT + ROUNDS, timeout=ms())
        values = block_values(brave)

        # The first "hello" goes into "Milk": the caret starts at its end and
        # typing there appends instead of splitting (test_009 asserts that).
        # Its Enter then splits, leaving an empty block, and each of the
        # remaining rounds types into the empty block the round before it left
        # behind. The last Enter leaves one more empty block, and that is the
        # trailing "".
        #
        # Compared as a multiset, not a list: DOM order is not visual order
        # (see support/blocks.py), so the order is not this test's business.
        expected = Counter(
            {
                "Grocery list": 1,
                "Milkhello": 1,
                WORD: ROUNDS - 1,
                "": 1,
                "Eggs": 1,
                "Bread": 1,
                "Butter": 1,
                "Coffee beans": 1,
            }
        )
        got = Counter(values)
        assert got == expected, (
            f"expected {dict(expected)}, got {dict(got)}. All blocks: {values}"
        )

    stage.close()
