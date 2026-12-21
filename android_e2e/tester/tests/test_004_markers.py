"""The two text markers and the selection derived from them.

Port of web's `web_e2e/tester/tests/test_013_markers.py` (its copy and delete
tests; the third one, which copies a link inside the span, needs the special
menu's link insertion, which the Android bus does not drive).

A marker is a position in a block's text, not a selection, and the selection is
whatever lies between the two in document order. That is what lets the span cross
blocks, which one editor per block cannot do on its own: every block is its own
CodeMirror with its own document. So the markers have to be placed by hand, one at
each end, and everything below is about whether the app agrees with that.

Marker 1 goes to position 2 of "Milk" (after "Mi") and marker 2 to position 2 of
"Eggs" (after "Eg"), so the span is "lk" then "Eg" and nothing else: the two
blocks are adjacent on the page.

Driving. The web suite clicks the menu's buttons and counts the badge elements in
the page. Android has no DOM to look at from the tester, so the same questions are
asked over the debug bus. Markers are placed the way a user places them: double
tap for the special menu, then press its button. Copy and delete still call the
menu's functions over the bus, and `marker_decorations` asks the editor how many
badges and highlight spans it actually drew.

The page. The server seeds Grocery list itself when the world is reset, so the
test opens that page and checks its five body blocks; nothing is typed or
retitled. Same blocks in the same order as web's test, so the span arithmetic
matches exactly.
"""

import time

GROCERY = "Grocery list"
BODY_BLOCKS = ["Milk", "Eggs", "Bread", "Butter", "Coffee beans"]
SPAN_AS_TEXT = "lk\nEg"

# Where the caret goes inside each edge block: after "Mi" and after "Eg".
MARKER_OFFSET = 2


def _body_blocks(android, page_id):
    """The page's non-title blocks in document order."""
    return [b for b in android.blocks(page_id) if not b["is_title"]]


def _await_decorations(android, block_id, badge1=None, badge2=None, highlight=None, timeout_secs=5.0):
    """Poll the editor's decoration counts until they match.

    The overlay reaches the editor from a Compose Effect that runs on the frame
    after the marker state changes, so a read issued in the same breath as a
    marker command can see the old counts. This is the same shape as web's
    `to_have_count`, which also waits rather than reading once.
    """
    deadline = time.time() + timeout_secs
    last = None
    while time.time() < deadline:
        last = android.marker_decorations(block_id)
        if (
            (badge1 is None or last["badge1"] == badge1)
            and (badge2 is None or last["badge2"] == badge2)
            and (highlight is None or last["highlight"] == highlight)
        ):
            return last
        time.sleep(0.05)
    raise AssertionError(
        f"decorations in block {block_id} never reached "
        f"badge1={badge1}, badge2={badge2}, highlight={highlight}; last saw {last}"
    )


def _block_with(android, page_id, text):
    for block in _body_blocks(android, page_id):
        if block["text"] == text:
            return block
    raise AssertionError(
        f"no body block holds {text!r}. Blocks: "
        f"{[b['text'] for b in _body_blocks(android, page_id)]}"
    )


def _open_seeded_grocery_list(android):
    """Open the server-seeded Grocery list and check its body blocks.

    The seed puts the five lines on the server; Android receives them on
    fresh_start. This only verifies them, it never types or retitles.
    """
    pages = [p for p in android.pages() if p["title"] == GROCERY]
    assert len(pages) == 1, f"expected exactly one seeded {GROCERY!r} page, got {pages}"
    page_id = pages[0]["page_id"]
    android.open_page(page_id)
    android.await_page_ready(page_id)

    values = [b["text"] for b in _body_blocks(android, page_id)]
    assert values == BODY_BLOCKS, f"the page holds {values}, expected {BODY_BLOCKS}"
    return page_id


def _open_grocery_with_two_markers(android):
    page_id = _open_seeded_grocery_list(android)

    milk = _block_with(android, page_id, "Milk")
    eggs = _block_with(android, page_id, "Eggs")

    print("### 1/4 caret to 2 in 'Milk', place marker 1 from the special menu")
    android.focus_block(milk["block_id"], offset=MARKER_OFFSET)
    android.double_tap(milk["block_id"])
    android.press_menu_button("Marker 1")

    print("### 2/4 caret to 2 in 'Eggs', place marker 2 from the special menu")
    android.focus_block(eggs["block_id"], offset=MARKER_OFFSET)
    android.double_tap(eggs["block_id"])
    android.press_menu_button("Marker 2")

    print("### 3/4 both markers exist and the span is a real selection")
    state = android.marker_state(page_id)
    assert state["marker1"]["block_id"] == milk["block_id"], f"marker 1: {state}"
    assert state["marker1"]["position"] == MARKER_OFFSET, f"marker 1: {state}"
    assert state["marker2"]["block_id"] == eggs["block_id"], f"marker 2: {state}"
    assert state["marker2"]["position"] == MARKER_OFFSET, f"marker 2: {state}"
    assert state["has_selection"], f"the span should be a selection: {state}"

    print("### 4/4 both badges drawn, and the highlight between them")
    _await_decorations(android, milk["block_id"], badge1=1, highlight=1)
    _await_decorations(android, eggs["block_id"], badge2=1, highlight=1)
    # The two blocks are adjacent, so nothing between them; Bread is the first
    # block after the span and must stay untouched.
    bread = _block_with(android, page_id, "Bread")
    _await_decorations(android, bread["block_id"], highlight=0)

    return page_id, milk, eggs


def test_copy_puts_the_selected_span_on_the_clipboard(clean_world):
    android = clean_world

    page_id, milk, eggs = _open_grocery_with_two_markers(android)

    print("### 1/3 copy")
    android.marker_action(page_id, "copy")

    print("### 2/3 the clipboard holds the span")
    copied = android.clipboard_text()
    assert copied == SPAN_AS_TEXT, (
        f"clipboard should hold {SPAN_AS_TEXT!r} (the span from 'Milk' to "
        f"'Eggs'), got {copied!r}"
    )

    print("### 3/3 copy left the page and the markers alone")
    values = [b["text"] for b in _body_blocks(android, page_id)]
    assert values == BODY_BLOCKS, f"copy changed the page: {values}"
    state = android.marker_state(page_id)
    assert state["marker1"]["block_id"] == milk["block_id"], f"marker 1 moved: {state}"
    assert state["marker2"]["block_id"] == eggs["block_id"], f"marker 2 moved: {state}"

    android.go_back()


def test_delete_removes_the_selected_span_across_two_blocks(clean_world):
    android = clean_world

    page_id, milk, eggs = _open_grocery_with_two_markers(android)

    print("### 1/3 delete")
    android.marker_action(page_id, "delete")

    print("### 2/3 the span is gone from both blocks")
    # The delete lands in the editors immediately; the page's stored copy is
    # written by the batcher's debounce, so reading `blocks` straight after the
    # action can still see the text before the delete. Wait for the store, the
    # same way `await_block_text` does everywhere else.
    android.await_block_text(page_id, milk["block_id"], "Mi")
    android.await_block_text(page_id, eggs["block_id"], "gs")
    values = [b["text"] for b in _body_blocks(android, page_id)]
    assert "Mi" in values, f"'Milk' should be down to 'Mi', blocks are {values}"
    assert "gs" in values, f"'Eggs' should be down to 'gs', blocks are {values}"
    assert "Milk" not in values and "Eggs" not in values, (
        f"the deleted span is still there: {values}"
    )

    print("### 3/3 both markers were cleared and no badge is drawn")
    state = android.marker_state(page_id)
    assert state["marker1"] is None, f"marker 1 should be cleared: {state}"
    assert state["marker2"] is None, f"marker 2 should be cleared: {state}"
    assert not state["has_selection"]
    for block in _body_blocks(android, page_id):
        _await_decorations(android, block["block_id"], badge1=0, badge2=0, highlight=0)

    # The two blocks are adjacent, so a cross-block delete keeps the count; only
    # the text inside them shrinks.
    assert len(_body_blocks(android, page_id)) == len(BODY_BLOCKS), (
        f"block count changed: {values}"
    )
    android.go_back()
