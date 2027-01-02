"""One reconcile covering every choice. Edge goes lonewolf, edits the title of
all three seed pages and adds three new ones. Then:
Grocery list: "Use server's". Work notes: "Use mine", title retyped in the
viewer. Ideas: never opened, "Always mine". New pages: added."""

import time

from support.blocks import (
    block_with_value,
    caret_to_end,
    open_page_from_menu,
    report_js_errors_on_failure,
    wait_for_value_in_blocks,
    watch_js_errors,
)
from support.client_db import read_titles
from support.db import wait_until_server_has_pages
from support.drift import LONEWOLF
from support.fresh_world import SEED_TITLES, fresh_world_with_three_pages
from support.narrate import announce_result, say_both
from support.popup import assert_no_error_popups
from support.read_conn_state import wait_for_conn_state
from support.reconcile import (
    click_chooser,
    click_done_in_viewer,
    click_send_and_finish,
    click_submit,
    go_to_menu,
    open_reconcile,
    pick_side,
    wait_for_reconcile_to_finish,
)
from support.test_events import enter_lonewolf

# Delivery to both clients after the send takes longer than the default.
_DELIVERY_SECS = 10.0


def _wait_for_exact_titles(page, wanted):
    deadline = time.time() + _DELIVERY_SECS
    titles = []
    while time.time() < deadline:
        try:
            titles = sorted(read_titles(page))
        except Exception:
            pass  # mid-reload
        if titles == sorted(wanted):
            return
        time.sleep(0.1)
    raise AssertionError(f"titles never became {sorted(wanted)}, last saw {titles}")


def _edit(page, old, added):
    block = block_with_value(page, old)
    caret_to_end(block)
    block.press_sequentially(added)


def test_reconcile(two_browser_stage, brave, edge):
    stage = two_browser_stage
    brave_errors = watch_js_errors(brave)
    edge_errors = watch_js_errors(edge)

    with announce_result(stage), report_js_errors_on_failure(brave_errors, edge_errors):
        say_both(stage, "Setup 1/2: fresh world, Edge goes lonewolf")
        fresh_world_with_three_pages(stage)
        enter_lonewolf(edge)
        wait_for_conn_state(edge, LONEWOLF)

        say_both(stage, "Setup 2/2: Edge edits three pages and adds three more")
        for title, count in (("Grocery list", 6), ("Work notes", 4), ("Ideas", 3)):
            open_page_from_menu(edge, title, count)
            if title == "Work notes":
                _edit(edge, "Call the client back", " today")
            _edit(edge, title, " v2")
            go_to_menu(edge)
        edited = [f"{t} v2" for t in SEED_TITLES]
        _wait_for_exact_titles(edge, edited)
        edge.evaluate("window.dispatchEvent(new CustomEvent('insert_three_pages'))")
        _wait_for_exact_titles(edge, edited + SEED_TITLES)
        # Titles show before the last body blocks are written.
        time.sleep(0.5)
        open_reconcile(edge)

        say_both(stage, "Step 1/3: Grocery list uses the server's, Work notes uses mine")
        index_of = {}
        for i in range(3):
            click_chooser(edge, i)
            index_of[edge.locator(".rp-pick-pane-block").first.inner_text().strip()] = i
            edge.get_by_role("button", name="Back", exact=True).click()

        click_chooser(edge, index_of["Grocery list v2"])
        pick_side(edge, "Use server's")
        click_done_in_viewer(edge)

        click_chooser(edge, index_of["Work notes v2"])
        pick_side(edge, "Use mine")
        edge.locator(".dv-textarea").first.fill("Work notes v3")
        click_done_in_viewer(edge)

        say_both(stage, "Step 2/3: Always mine for the rest, then send")
        edge.get_by_role("button", name="Always mine", exact=True).click()
        click_submit(edge)
        click_send_and_finish(edge)
        wait_for_reconcile_to_finish(edge)
        go_to_menu(edge)

        say_both(stage, "Step 3/3: checking both browsers")
        expected = ["Grocery list", "Work notes v3", "Ideas v2"] + SEED_TITLES
        wait_until_server_has_pages(6)
        for page in (edge, brave):
            _wait_for_exact_titles(page, expected)
            open_page_from_menu(page, "Work notes v3", 4)
            values = wait_for_value_in_blocks(page, "Call the client back today")
            assert "Call the client back today" in values, f"Work notes: {values}"
            go_to_menu(page)
            assert_no_error_popups(page)