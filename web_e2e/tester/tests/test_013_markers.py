"""The two text markers and the selection derived from them.

A marker is a position in a block's text, not a selection, and the selection
is whatever lies between the two in document order. That is what lets the span
cross blocks, which CodeMirror cannot do on its own: every block is its own
editor with its own document. So the markers have to be placed by hand, one at
each end, and everything below is about whether the app agrees with that.

Marker 1 goes to position 2 of "Milk" (after "Mi") and marker 2 to position 2
of "Eggs" (after "Eg"), so the span is "lk" then "Eg" and nothing else: the
two blocks are adjacent on the page."""

import re

from playwright.sync_api import expect

from support.blocks import (
    BLOCKS,
    block_values,
    block_with_value,
    caret_to,
    caret_to_end,
    open_page_from_menu,
    report_js_errors_on_failure,
    wait_for_block_containing,
    watch_js_errors,
)
from support.links import insert_link_to_page
from support.fresh_world import fresh_world_with_three_pages
from support.markers import (
    click_marker_action,
    grant_clipboard,
    open_marker_menu,
    open_special_menu,
    place_marker,
    read_clipboard,
)
from support.narrate import announce_result, say_both
from support.popup import clear_popup_log, wait_for_popup
from support.timeouts import ms

GROCERY = "Grocery list"
BLOCK_COUNT = 6
SPAN_AS_TEXT = "lk\nEg"


def _open_grocery_with_two_markers(stage):
    brave = stage.brave
    fresh_world_with_three_pages(stage)
    open_page_from_menu(brave, GROCERY, BLOCK_COUNT)
    clear_popup_log(brave)
    grant_clipboard(brave)

    # Click into the block first, the way a person would. Placing a marker
    # uses the caret the app last heard about, and that only gets written
    # while an editor is focused.
    say_both(stage, "1/4 click into 'Milk', caret to 2, Ctrl+E, place marker 1")
    milk = block_with_value(brave, "Milk")
    milk.click()
    caret_to(milk, 2)
    open_special_menu(brave)
    place_marker(brave, 1)

    say_both(stage, "2/4 click into 'Eggs', caret to 2, Ctrl+E, place marker 2")
    eggs = block_with_value(brave, "Eggs")
    eggs.click()
    caret_to(eggs, 2)
    open_special_menu(brave)
    place_marker(brave, 2)

    say_both(stage, "3/4 checking both badges are drawn where they were placed")
    expect(block_with_value(brave, "Milk").locator(".cm-marker-badge-1")).to_have_count(
        1, timeout=ms()
    )
    expect(block_with_value(brave, "Eggs").locator(".cm-marker-badge-2")).to_have_count(
        1, timeout=ms()
    )

    say_both(stage, "4/4 checking the text between them is highlighted")
    expect(block_with_value(brave, "Milk").locator(".cm-marker-highlight")).to_have_count(
        1, timeout=ms()
    )
    expect(block_with_value(brave, "Eggs").locator(".cm-marker-highlight")).to_have_count(
        1, timeout=ms()
    )
    expect(block_with_value(brave, "Bread").locator(".cm-marker-highlight")).to_have_count(
        0, timeout=ms()
    )
    return brave


def test_copy_puts_the_selected_span_on_the_clipboard(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = _open_grocery_with_two_markers(stage)

        say_both(stage, "1/3 Ctrl+E, open the marker menu, click Copy")
        open_marker_menu(brave)
        click_marker_action(brave, "Copy")

        say_both(stage, "2/3 waiting for the app to confirm the copy")
        wait_for_popup(brave, "success", "copied")

        say_both(stage, "3/3 reading the clipboard back")
        copied = read_clipboard(brave)
        assert copied == SPAN_AS_TEXT, (
            f"clipboard should hold {SPAN_AS_TEXT!r} (the span from 'Milk' to "
            f"'Eggs'), got {copied!r}"
        )

        say_both(stage, "4/3 checking the page is unchanged by a copy")
        values = block_values(brave)
        assert "Milk" in values and "Eggs" in values, f"copy changed the page: {values}"

    stage.close()


def test_delete_removes_the_selected_span_across_two_blocks(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = _open_grocery_with_two_markers(stage)

        say_both(stage, "1/3 Ctrl+E, open the marker menu, click Delete")
        open_marker_menu(brave)
        click_marker_action(brave, "Delete")

        say_both(stage, "2/3 checking the span is gone from both blocks")
        values = block_values(brave)
        assert "Mi" in values, f"'Milk' should be down to 'Mi', blocks are {values}"
        assert "gs" in values, f"'Eggs' should be down to 'gs', blocks are {values}"
        assert "Milk" not in values and "Eggs" not in values, (
            f"the deleted span is still there: {values}"
        )

        say_both(stage, "3/3 checking both markers were cleared")
        expect(brave.locator(".cm-marker-badge")).to_have_count(0, timeout=ms())
        expect(brave.locator(BLOCKS)).to_have_count(BLOCK_COUNT, timeout=ms())

    stage.close()


def test_copy_keeps_a_link_inside_the_span_as_raw_syntax(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = stage.brave
        fresh_world_with_three_pages(stage)
        open_page_from_menu(brave, GROCERY, BLOCK_COUNT)
        clear_popup_log(brave)
        grant_clipboard(brave)

        say_both(stage, "1/4 caret to the end of 'Milk', insert a link to 'Ideas'")
        milk = block_with_value(brave, "Milk")
        caret_to_end(milk)
        insert_link_to_page(brave, "Ideas")

        say_both(stage, "2/4 reading the link out of the block, and off the screen")
        values = wait_for_block_containing(brave, "[[PageNav|")
        milk_text = next((v for v in values if "[[PageNav|" in v), None)
        assert milk_text is not None, f"the link never reached the block: {values}"
        found = re.search(r"\[\[PageNav\|[^\]]+\]\]", milk_text)
        assert found is not None, (
            f"the block's link is not in the shape a copied link is expected in: "
            f"{milk_text!r}"
        )
        link = found.group(0)
        milk_block = brave.locator(BLOCKS).nth(values.index(milk_text))
        expect(milk_block.locator(".cm-wikilink")).to_have_text("Ideas", timeout=ms())

        say_both(stage, "3/4 marker 1 at 2 in 'Milk', marker 2 at 2 in 'Eggs'")
        caret_to(milk_block, 2)
        open_special_menu(brave)
        place_marker(brave, 1)

        eggs = block_with_value(brave, "Eggs")
        caret_to(eggs, 2)
        open_special_menu(brave)
        place_marker(brave, 2)

        say_both(stage, "4/4 Copy, then check the clipboard holds the raw syntax")
        open_marker_menu(brave)
        click_marker_action(brave, "Copy")
        wait_for_popup(brave, "success", "copied")

        copied = read_clipboard(brave)
        expected = f"lk{link}\nEg"
        assert copied == expected, (
            f"the clipboard should hold the link's raw syntax, {expected!r}, "
            f"got {copied!r}"
        )
        assert "Ideas" not in copied, (
            f"the clipboard holds the title shown on screen instead of the "
            f"syntax: {copied!r}"
        )

    stage.close()
