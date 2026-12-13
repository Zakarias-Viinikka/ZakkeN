"""Typing into the web client from the android suite.

Every block wrapper carries `data-markdown-editor-id`, and `window.cmBridge`
reads and writes CodeMirror behind it. `web_e2e/tester/support/blocks.py`
has the full copy of these helpers; this is the slice the sync test needs,
kept here so the android suite doesn't depend on the other tree.
"""

import re

from playwright.sync_api import Page, expect

from support.timeouts import ms

BLOCKS = "div.ps-content"

CHECK_HAS_LIVE_EDITOR = (
    "e => ({"
    "  id: e.getAttribute('data-markdown-editor-id'),"
    "  mounted: !!e.querySelector('.cm-editor'),"
    "})"
)


def _check(info: dict, what: str) -> str:
    if not info["id"]:
        raise AssertionError(
            f"{what} has no data-markdown-editor-id; the bridge can't reach its CodeMirror"
        )
    if not info["mounted"]:
        raise AssertionError(
            f"{what} has an editor id ({info['id']}) but no .cm-editor behind it, "
            "so the bridge would answer '' for text that isn't there"
        )
    return info["id"]


def _editor_ids(page: Page) -> list[str]:
    rows = page.eval_on_selector_all(BLOCKS, f"els => els.map({CHECK_HAS_LIVE_EDITOR})")
    return [_check(row, f"block #{i}") for i, row in enumerate(rows)]


def block_values(page: Page) -> list[str]:
    ids = _editor_ids(page)
    return page.evaluate("ids => ids.map(id => window.cmBridge.getText(id))", ids)


def open_page_from_menu(page: Page, title: str, block_count: int) -> None:
    button = page.locator("button.title_button", has_text=title)
    expect(button).to_have_count(1, timeout=ms())
    button.click()
    expect(page).to_have_url(re.compile(r"/MainContent/"), timeout=ms())
    expect(page.locator(BLOCKS)).to_have_count(block_count, timeout=ms())


def type_at_end_of_block(page: Page, current_text: str, typed: str) -> None:
    """Focus the block whose text is `current_text`, put the caret after the
    last character, and type `typed` through the real keyboard. Fails if the
    caret doesn't read back, because the bridge clamps silently."""
    values = block_values(page)
    if current_text not in values:
        raise AssertionError(f"no block with text {current_text!r}; blocks are {values}")
    eid = _editor_ids(page)[values.index(current_text)]

    length = int(page.evaluate("id => window.cmBridge.getText(id).length", eid))
    page.evaluate(
        "([id, n]) => { window.cmBridge.focusKeepCaret(id); "
        "window.cmBridge.setSelection(id, n, n); }",
        [eid, length],
    )
    got = int(page.evaluate("id => window.cmBridge.getSelection(id)[1]", eid))
    if got != length:
        raise AssertionError(
            f"caret read back at {got} after asking for {length} on editor {eid}"
        )
    page.keyboard.type(typed)
