"""Block and caret behaviour that isn't specific to a known audit bug:
Enter split, backspace merge, delete empty block, caret after split, and
plain typing. Each of these should pass today. A failure here points at a
regression in the markdown editor, the caret logic, or the drag black
box's write-back — all three were touched by the 2026-11-30 refactor."""

from playwright.sync_api import expect

from support.blocks import (
    BLOCKS,
    block_values,
    block_with_value,
    caret_position,
    caret_to,
    caret_to_end,
    open_page_from_menu,
    report_js_errors_on_failure,
    watch_js_errors,
)
from support import speed
from support.fresh_world import fresh_world_with_three_pages
from support.narrate import announce_result, say_both
from support.timeouts import ms

GROCERY = "Grocery list"
BLOCK_COUNT = 6


def _open_grocery(stage):
    brave = stage.brave
    fresh_world_with_three_pages(stage)
    say_both(stage, "opening Grocery list")
    open_page_from_menu(brave, GROCERY, BLOCK_COUNT)
    return brave


def test_enter_at_end_of_block_splits_into_a_new_empty_block(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = _open_grocery(stage)

        say_both(stage, "1/3 caret to end of 'Milk', press Enter")
        caret_to_end(block_with_value(brave, "Milk"))
        brave.keyboard.press("Enter")
        speed.sleep(0.3)

        say_both(stage, "2/3 checking block count grew to 7")
        expect(brave.locator(BLOCKS)).to_have_count(BLOCK_COUNT + 1, timeout=ms())

        say_both(stage, "3/3 checking 'Milk' is unchanged and there's an empty block after it")
        values = block_values(brave)
        assert "Milk" in values, f"'Milk' disappeared after the split: {values}"
        assert "" in values, f"splitting at the end didn't leave an empty block: {values}"

    stage.close()


def test_enter_in_middle_of_block_splits_text_at_the_caret(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = _open_grocery(stage)

        say_both(stage, "1/3 caret to 2 (after 'Mi') in 'Milk', press Enter")
        caret_to(block_with_value(brave, "Milk"), 2)
        brave.keyboard.press("Enter")
        speed.sleep(0.3)

        say_both(stage, "2/3 checking the split produced 'Mi' and 'lk'")
        values = block_values(brave)
        assert "Mi" in values, f"splitting 'Milk' after 'Mi' didn't leave 'Mi': {values}"
        assert "lk" in values, f"splitting 'Milk' after 'Mi' didn't leave 'lk': {values}"
        assert "Milk" not in values, f"'Milk' should be gone after the split: {values}"

        say_both(stage, "3/3 checking the caret is at position 0 of the new 'lk' block")
        pos = caret_position(block_with_value(brave, "lk"))
        assert pos == 0, f"caret should be at 0 of 'lk' but is at {pos}"

    stage.close()


def test_backspace_on_empty_block_removes_it(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = _open_grocery(stage)

        say_both(stage, "1/3 Enter at the end of 'Milk' creates an empty block")
        caret_to_end(block_with_value(brave, "Milk"))
        brave.keyboard.press("Enter")
        speed.sleep(0.3)
        expect(brave.locator(BLOCKS)).to_have_count(BLOCK_COUNT + 1, timeout=ms())

        say_both(stage, "2/3 pressing Backspace inside the empty block")
        values = block_values(brave)
        assert "" in values, f"the split didn't leave an empty block to delete: {values}"
        empty_index = values.index("")
        caret_to(brave.locator(BLOCKS).nth(empty_index), 0)
        brave.keyboard.press("Backspace")
        speed.sleep(0.3)

        say_both(stage, "3/3 checking block count is back to 6 and 'Milk' survived")
        expect(brave.locator(BLOCKS)).to_have_count(BLOCK_COUNT, timeout=ms())
        assert "Milk" in block_values(brave), "'Milk' should still be on the page"

    stage.close()


def test_backspace_at_start_of_nonempty_block_merges_with_the_one_above(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = _open_grocery(stage)

        say_both(stage, "1/3 caret to position 0 of 'Eggs', press Backspace")
        caret_to(block_with_value(brave, "Eggs"), 0)
        brave.keyboard.press("Backspace")
        speed.sleep(0.3)

        say_both(stage, "2/3 checking block count dropped to 5")
        expect(brave.locator(BLOCKS)).to_have_count(BLOCK_COUNT - 1, timeout=ms())

        say_both(stage, "3/3 checking 'Eggs' merged into 'Milk'")
        values = block_values(brave)
        assert "MilkEggs" in values, (
            f"'Eggs' should have merged into 'Milk' giving 'MilkEggs', blocks are {values}"
        )

        say_both(stage, "4/3 caret at position 0 of 'Milk', Backspace must do nothing")
        caret_to(block_with_value(brave, "MilkEggs"), 0)
        brave.keyboard.press("Backspace")
        speed.sleep(0.3)
        expect(brave.locator(BLOCKS)).to_have_count(BLOCK_COUNT - 1, timeout=ms())

    stage.close()


def test_typing_at_end_of_block_appends_without_splitting(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = _open_grocery(stage)

        say_both(stage, "1/2 caret to end of 'Milk', type 'X'")
        caret_to_end(block_with_value(brave, "Milk"))
        brave.keyboard.type("X")
        speed.sleep(0.3)

        say_both(stage, "2/2 checking 'MilkX' appeared and block count is still 6")
        values = block_values(brave)
        assert "MilkX" in values, f"typing 'X' should have produced 'MilkX', got {values}"
        assert len(values) == BLOCK_COUNT, (
            f"typing shouldn't create blocks, expected {BLOCK_COUNT}, got {len(values)}: {values}"
        )

    stage.close()
