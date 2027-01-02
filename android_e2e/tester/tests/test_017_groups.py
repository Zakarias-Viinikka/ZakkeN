"""Groups: the two marker rows, the hide toggle, deleting a group at the caret,
the auto-removal of an emptied group, and the refusals.

Android's group rules are a pure port of web's (editor/group_structure.kt is
web_interface/src/group_structure.rs). The page is built here through the step
runner, one line per block.

One test, one world: the phases run in order on the same page, and each one
leaves the rows it found. That is what the app itself looks like - a person
groups, ungroups, groups again - and it costs one fresh start instead of five.

Driving. Every group action goes through the same PageSession entry point the
UI calls: `marker_action(op="group")` is the marker menu's Group button,
`toggle_group` is the group header's toggle button, `delete_group_at_caret` is
the special menu's "delete group" row. `group_state` reports the rows the group
rules read (kind, group_id, hide_group, whether the row is drawn hidden) plus
the spans, so a test can assert the structure the way web's tests assert on the
DOM.

Popups. An uninvited GlobalPopup fails a run, so the refusal phase reads the
log itself and asserts web's exact messages.
"""

import time

from support.android import logcat
from support.android.app import delete_block_step, key_step, type_step

TITLE = "Groups"
BODY_BLOCKS = ["Alpha", "Beta", "Gamma", "Delta"]


def _make_page(android):
    """The page: a title plus the four body blocks, one per line."""
    page_id = android.create_page(TITLE)
    android.open_page(page_id)
    android.await_page_ready(page_id)

    steps = []
    for index, text in enumerate(BODY_BLOCKS):
        steps.append(type_step(text, row=-1))
        if index < len(BODY_BLOCKS) - 1:
            steps.append(key_step("Enter", row=-1))
    result = android.run_steps(steps, page_id)
    assert result["settled"], f"typing the list did not settle: {result}"
    assert not result["unhandled_keys"], f"unhandled keys while typing: {result}"

    texts = [row["text"] for row in android.group_state(page_id)["rows"]]
    assert texts == [TITLE] + BODY_BLOCKS, (
        f"the page holds {texts}, expected {[TITLE] + BODY_BLOCKS}"
    )
    return page_id


def _block_id(android, page_id, text):
    for row in android.group_state(page_id)["rows"]:
        if row["text"] == text:
            return row["block_id"]
    raise AssertionError(f"no row holds {text!r}")


def _place_marker(android, page_id, block_id, which, offset):
    """Caret to `offset` in the block, then place marker 1 or 2 there."""
    android.focus_block(block_id, offset=offset)
    android.place_marker(page_id, block_id, which)


def _group_between(android, page_id, first_text, last_text):
    """Mark from first_text to last_text and press Group, the way the marker
    menu does."""
    first = _block_id(android, page_id, first_text)
    last = _block_id(android, page_id, last_text)
    _place_marker(android, page_id, first, 1, offset=0)
    _place_marker(android, page_id, last, 2, offset=1)
    android.marker_action(page_id, "group")
    return android.group_state(page_id)


def _await_popup(android, seen, wanted, timeout_secs=3.0):
    """The messages logged since [seen] so far, once the first new one has
    arrived. The app logs the popup on its own thread, so a dump taken in the
    same breath as the command that asked for it can still miss the line."""
    deadline = time.time() + timeout_secs
    messages = []
    while time.time() < deadline:
        messages = [message for _, message in logcat.popups()]
        if len(messages) > seen:
            return messages
        time.sleep(0.05)
    raise AssertionError(
        f"no popup was logged within {timeout_secs}s (wanted {wanted!r}, saw {messages})"
    )


def _await_mirror(android, page_id, timeout_secs=5.0):
    """The session's rows, once the stored rows read back in the same order and
    with the same text. The batcher writes on its 500 ms debounce, so the mirror
    lags the open page right after an action."""
    deadline = time.time() + timeout_secs
    last = "nothing read yet"
    while time.time() < deadline:
        state = android.group_state(page_id)
        mirror = android.blocks(page_id)
        session_pairs = [(r["block_id"], r["text"]) for r in state["rows"]]
        mirror_pairs = [(b["block_id"], b["text"]) for b in mirror]
        if session_pairs == mirror_pairs:
            return state
        last = f"session={session_pairs} mirror={mirror_pairs}"
        time.sleep(0.05)
    raise AssertionError(
        f"the stored rows never matched the open page within {timeout_secs}s: {last}"
    )


def test_groups_through_the_bus(clean_world):
    android = clean_world

    page_id = _make_page(android)

    # ---- 1: group from two markers ------------------------------------
    print("### 1/5 markers in 'Beta' and 'Gamma', then the Group button")
    state = _group_between(android, page_id, "Beta", "Gamma")

    kinds = [(r["text"], r["kind"]) for r in state["rows"]]
    assert kinds == [
        (TITLE, "text"),
        ("Alpha", "text"),
        ("", "start"),
        ("Beta", "text"),
        ("Gamma", "text"),
        ("", "end"),
        ("Delta", "text"),
    ], f"the rows are {kinds}"
    assert len(state["spans"]) == 1, f"spans: {state['spans']}"
    span = state["spans"][0]
    start_row, end_row = state["rows"][2], state["rows"][5]
    assert span["start_index"] == 2 and span["end_index"] == 5, f"span: {span}"
    assert span["start_block_id"] == start_row["block_id"], f"span: {span}"
    assert span["end_block_id"] == end_row["block_id"], f"span: {span}"
    assert span["hide_group"] is False, f"span: {span}"
    assert start_row["group_id"] == end_row["group_id"] == span["group_id"], (
        f"start={start_row} end={end_row} span={span}"
    )
    assert start_row["hide_group"] is False, f"a fresh group is open: {start_row}"
    for row in state["rows"]:
        assert row["hidden"] is False, f"nothing is collapsed yet: {row}"

    markers = android.marker_state(page_id)
    assert markers["marker1"] is None, f"marker 1 should be cleared: {markers}"
    assert markers["marker2"] is None, f"marker 2 should be cleared: {markers}"

    # ---- 2: hide toggle ------------------------------------------------
    print("### 2/5 the toggle button hides the children and the group_end")
    start_id = span["start_block_id"]
    state = android.toggle_group(page_id, start_id)
    assert state["rows"][2]["hide_group"] is True, f"the start row: {state['rows'][2]}"
    assert state["spans"][0]["hide_group"] is True, f"spans: {state['spans']}"
    hidden = [(r["text"], r["hidden"]) for r in state["rows"]]
    assert hidden == [
        (TITLE, False),
        ("Alpha", False),
        ("", False),
        ("Beta", True),
        ("Gamma", True),
        ("", True),
        ("Delta", False),
    ], f"hidden flags: {hidden}"

    print("### 3/5 toggling again shows it, and the meta reached the store")
    state = android.toggle_group(page_id, start_id)
    assert state["rows"][2]["hide_group"] is False, f"the start row: {state['rows'][2]}"
    assert state["spans"][0]["hide_group"] is False
    for row in state["rows"]:
        assert row["hidden"] is False, f"nothing should be hidden now: {row}"
    _await_mirror(android, page_id)

    # ---- 3: delete group at caret --------------------------------------
    print("### 4/5 delete the group from a child inside it")
    beta = _block_id(android, page_id, "Beta")
    state = android.delete_group_at_caret(page_id, beta)
    texts = [row["text"] for row in state["rows"]]
    assert texts == [TITLE] + BODY_BLOCKS, f"the rows are {texts}"
    assert state["spans"] == [], f"the span should be gone: {state['spans']}"
    for row in state["rows"]:
        assert row["kind"] == "text", f"a marker row is left over: {row}"

    # ---- 4: the refusals, each with web's message ----------------------
    print("### 5/5 the refusals")
    # Only now: the page setup is not what is being asserted.
    logcat.clear()
    seen = 0

    android.marker_action(page_id, "group")
    messages = _await_popup(android, seen, "Place both markers first.")
    assert messages[seen:] == ["Place both markers first."], f"popups: {messages}"
    seen = len(messages)
    assert android.group_state(page_id)["spans"] == [], "a refused group must create nothing"

    android.delete_group_at_caret(page_id, beta)
    messages = _await_popup(android, seen, "The caret is not inside a group.")
    assert messages[seen:] == ["The caret is not inside a group."], f"popups: {messages}"
    seen = len(messages)

    state = _group_between(android, page_id, "Beta", "Gamma")
    assert len(state["spans"]) == 1, f"the group should exist: {state['spans']}"
    alpha = _block_id(android, page_id, "Alpha")
    delta = _block_id(android, page_id, "Delta")
    _place_marker(android, page_id, alpha, 1, offset=0)
    _place_marker(android, page_id, delta, 2, offset=1)
    android.marker_action(page_id, "group")
    messages = _await_popup(android, seen, "Cannot group: the range touches an existing group.")
    assert messages[seen:] == ["Cannot group: the range touches an existing group."], (
        f"popups: {messages}"
    )
    state = android.group_state(page_id)
    assert len(state["spans"]) == 1, f"the refused group must not have been made: {state['spans']}"

    # ---- 5: an emptied group takes its marker rows with it -------------
    print("### cleanup: delete that group, then empty a one-block group")
    beta = _block_id(android, page_id, "Beta")
    state = android.delete_group_at_caret(page_id, beta)
    assert state["spans"] == [], f"the span should be gone: {state['spans']}"

    print("### 6/6 both markers in 'Beta', so the group holds that one block")
    _place_marker(android, page_id, beta, 1, offset=0)
    _place_marker(android, page_id, beta, 2, offset=1)
    android.marker_action(page_id, "group")
    state = android.group_state(page_id)
    kinds = [(r["text"], r["kind"]) for r in state["rows"]]
    assert kinds == [
        (TITLE, "text"),
        ("Alpha", "text"),
        ("", "start"),
        ("Beta", "text"),
        ("", "end"),
        ("Gamma", "text"),
        ("Delta", "text"),
    ], f"the rows are {kinds}"

    beta_index = next(r["index"] for r in state["rows"] if r["block_id"] == beta)
    # The group's start/end rows were just created and the editor is still
    # laying them out. Give it a moment so the delete's caret placement into
    # the adjacent block has a live target (see placeCaretInBlockOnceItsEditorIsReady).
    time.sleep(0.5)
    result = android.run_steps([delete_block_step(beta_index)], page_id)
    assert result["settled"], f"deleting the child did not settle: {result}"
    state = android.group_state(page_id)
    texts = [row["text"] for row in state["rows"]]
    assert texts == [TITLE, "Alpha", "Gamma", "Delta"], f"the rows are {texts}"
    assert state["spans"] == [], f"the emptied group should be gone: {state['spans']}"

    _await_mirror(android, page_id)
    android.go_back()