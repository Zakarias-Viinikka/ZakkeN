"""Page-level helpers for tests that look at and type into blocks.
Blocks are found by their text, never by position: DOM order is not
visual order."""

import re
import time
from contextlib import contextmanager

from playwright.sync_api import Locator, Page, expect

from support.seconds import seconds

BLOCKS = "div.ps-content"


def watch_js_errors(page: Page) -> list[str]:
    """Collects uncaught page errors and wasm panics for this page. The
    shared `page` fixture does this for itself, but stage pages are not it.
    The list is read by report_js_errors_on_failure, not by the test body,
    so keep the return value and hand it to that context manager."""
    errors: list[str] = []
    page.on("pageerror", lambda e: errors.append(f"pageerror: {e}"))

    def on_console(msg):
        if msg.type == "error" and "panicked" in msg.text:
            errors.append(f"panic: {msg.text}")

    page.on("console", on_console)
    return errors


def _plain_crash_sentence(errors: list[str]) -> str:
    for err in errors:
        if err.startswith("panic:"):
            lines = err.splitlines()
            what = lines[1].strip() if len(lines) > 1 else "unknown reason"
            return f"The app crashed ({what})."
    first = errors[0].splitlines()[0] if errors else "unknown"
    return f"The app hit an error ({first})."


@contextmanager
def report_js_errors_on_failure(*error_lists):
    """Fails the test on both paths: a body that raised, so the crash is
    reported next to the assertion that tripped over it, and a body that
    finished cleanly while the page had logged an error.

    The second case is the one that used to slip through. A wasm panic can
    fire after the last assertion, or leave the asserted DOM intact, and
    nothing looked at the list unless an AssertionError had already been
    raised. Checking on clean exit is what makes the test fail on a panic
    that happens late."""
    try:
        yield
    except AssertionError as e:
        seen = [err for errors in error_lists for err in errors]
        if seen:
            raise AssertionError(
                f"{_plain_crash_sentence(seen)} {e}\njs errors seen: {seen}"
            ) from e
        raise
    seen = [err for errors in error_lists for err in errors]
    if seen:
        raise AssertionError(
            f"{_plain_crash_sentence(seen)} The test body finished, "
            f"but the page logged errors.\njs errors seen: {seen}"
        )


CHECK_HAS_LIVE_EDITOR = (
    "e => ({"
    "  id: e.getAttribute('data-markdown-editor-id'),"
    "  mounted: !!e.querySelector('.cm-editor'),"
    "})"
)


def _check_block_has_a_live_editor(info: dict, what: str) -> str:
    """The one place the "this block can actually be talked to" rule lives.

    Both checks are load-bearing. A wrapper without the attribute used to come
    through as `None`, which made a check like `"Milk" not in values` pass
    without proving anything. A wrapper whose editor has not been created yet is
    worse: the bridge answers `""` for an unknown id, so `"" in values` passes
    for a block that isn't there.
    """
    if not info["id"]:
        raise AssertionError(
            f"{what} has no data-markdown-editor-id attribute; the helpers "
            "can't talk to CodeMirror without it"
        )
    if not info["mounted"]:
        raise AssertionError(
            f"{what} carries a data-markdown-editor-id ({info['id']}) but has "
            "no mounted CodeMirror. getText answers '' for an editor that "
            "doesn't exist, which would pass an empty-block check without "
            "proving anything"
        )
    return info["id"]


def _editor_ids(page: Page) -> list[str]:
    """The data-markdown-editor-id of every block on the page, checking each
    one actually has a live CodeMirror behind it."""
    rows = page.eval_on_selector_all(BLOCKS, f"els => els.map({CHECK_HAS_LIVE_EDITOR})")
    return [
        _check_block_has_a_live_editor(row, f"block #{i} ({BLOCKS})")
        for i, row in enumerate(rows)
    ]


def wait_for_editors_mounted(page: Page, block_count: int) -> None:
    """The wrapper divs appear before CodeMirror mounts inside them. The
    bridge can't be talked to until each block has a .cm-editor; waiting
    here keeps block_values from tripping over a half-mounted page."""
    from support.timeouts import ms
    expect(page.locator(f"{BLOCKS} .cm-editor")).to_have_count(
        block_count, timeout=ms()
    )


def open_page_from_menu(page: Page, title: str, block_count: int) -> None:
    button = page.locator("button.title_button", has_text=title)
    from support.timeouts import ms
    expect(button).to_have_count(1, timeout=ms())
    button.click()
    from support.timeouts import ms
    expect(page).to_have_url(re.compile(r"/MainContent/"), timeout=ms())
    from support.timeouts import ms
    expect(page.locator(BLOCKS)).to_have_count(block_count, timeout=ms())
    wait_for_editors_mounted(page, block_count)


def reload_and_wait_for_blocks(page: Page, block_count: int) -> None:
    page.reload()
    from support.timeouts import ms
    expect(page.locator(BLOCKS)).to_have_count(block_count, timeout=ms())
    wait_for_editors_mounted(page, block_count)


def block_values(page: Page) -> list[str]:
    """Text of each block, read through the CodeMirror bridge. The wrapper
    div carries data-markdown-editor-id; the bridge's `getText` needs that.
    Raises rather than returning a hole if any block has no editor behind
    it — see _editor_ids."""
    ids = _editor_ids(page)
    return page.evaluate(
        "ids => ids.map(id => window.cmBridge.getText(id))",
        ids,
    )


def block_with_value(page: Page, value: str) -> Locator:
    values = block_values(page)
    if value not in values:
        raise AssertionError(f"no block with text {value!r}, blocks are {values}")
    return page.locator(BLOCKS).nth(values.index(value))


def wait_for_value_in_blocks(page: Page, value: str, timeout_secs: float = None) -> list[str]:
    """Polls until some block has exactly `value`. Returns the last list of
    block texts either way, so the caller can assert and print it."""
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    deadline = time.time() + timeout_secs
    values = block_values(page)
    while time.time() < deadline and value not in values:
        time.sleep(0.1)
        values = block_values(page)
    return values


def _editor_id(block: Locator) -> str:
    info = block.evaluate(CHECK_HAS_LIVE_EDITOR)
    return _check_block_has_a_live_editor(info, "this block wrapper")


def _selection(block: Locator, eid: str) -> tuple[int, int]:
    anchor, head = block.page.evaluate(
        "(id) => window.cmBridge.getSelection(id)", eid
    )
    return int(anchor), int(head)


def _set_selection_and_check(block: Locator, start: int, end: int) -> None:
    """Set [start, end) through the bridge, focus without moving the caret,
    then read both back.

    The read-back is the point. setSelection silently clamps, focusKeepCaret
    silently no-ops, and every one of these calls silently does nothing when
    the bridge doesn't know the id. Without the read-back a dead bridge
    looks like a passing test until a later keypress misbehaves."""
    eid = _editor_id(block)
    # Focus first, then set the selection. The editor only reports a caret
    # while it has focus, so a selection set before focusing is never
    # reported: the app keeps whatever position it had, which is how a
    # caller ends up acting on a stale one. The app's own click path has
    # the focus already, which is why this order looked fine until
    # something depended on it.
    block.page.evaluate(
        "([id, a, b]) => { window.cmBridge.focusKeepCaret(id); "
        "window.cmBridge.setSelection(id, a, b); }",
        [eid, start, end],
    )
    got = _selection(block, eid)
    if got != (start, end):
        raise AssertionError(
            f"selection read back as {got} after asking for ({start}, {end}) "
            f"on editor {eid}; the bridge clamped it or ignored the call"
        )


def select_range(block: Locator, start: int, end: int) -> None:
    """Set the CodeMirror selection to [start, end) (UTF-16 offsets) and focus
    without moving the caret. Fails if the selection doesn't read back."""
    _set_selection_and_check(block, start, end)


def caret_to_end(block: Locator) -> None:
    eid = _editor_id(block)
    n = int(
        block.page.evaluate("(id) => window.cmBridge.getText(id).length", eid)
    )
    _set_selection_and_check(block, n, n)


def caret_position(block: Locator) -> int:
    """Current head position (UTF-16 offset) in the block's editor."""
    eid = _editor_id(block)
    return _selection(block, eid)[1]


def caret_to(block: Locator, pos: int) -> None:
    """Place the caret at `pos` (UTF-16 offset), focus, and check it landed."""
    _set_selection_and_check(block, pos, pos)


def wait_for_block_containing(
    page: Page, needle: str, timeout_secs: float = None
) -> list[str]:
    """Polls until some block's text contains `needle`. Returns the last list
    of block texts either way, so the caller can pick the block out and print
    everything on failure. `wait_for_value_in_blocks` is the exact-match
    version of this; this one is for blocks whose text is built by the app."""
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    deadline = time.time() + timeout_secs
    values = block_values(page)
    while time.time() < deadline and not any(needle in v for v in values):
        time.sleep(0.1)
        values = block_values(page)
    return values
