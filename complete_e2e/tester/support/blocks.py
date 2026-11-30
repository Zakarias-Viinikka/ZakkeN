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
    shared `page` fixture does this for itself, but stage pages are not it."""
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
    try:
        yield
    except AssertionError as e:
        seen = [err for errors in error_lists for err in errors]
        if seen:
            raise AssertionError(
                f"{_plain_crash_sentence(seen)} {e}\njs errors seen: {seen}"
            ) from e
        raise


def open_page_from_menu(page: Page, title: str, block_count: int) -> None:
    button = page.locator("button.title_button", has_text=title)
    from support.timeouts import ms
    expect(button).to_have_count(1, timeout=ms())
    button.click()
    from support.timeouts import ms
    expect(page).to_have_url(re.compile(r"/MainContent/"), timeout=ms())
    from support.timeouts import ms
    expect(page.locator(BLOCKS)).to_have_count(block_count, timeout=ms())


def reload_and_wait_for_blocks(page: Page, block_count: int) -> None:
    page.reload()
    from support.timeouts import ms
    expect(page.locator(BLOCKS)).to_have_count(block_count, timeout=ms())


def block_values(page: Page) -> list[str]:
    """Text of each block, read through the CodeMirror bridge. The wrapper
    div carries data-markdown-editor-id; the bridge's `getText` needs that."""
    return page.eval_on_selector_all(
        BLOCKS,
        "els => els.map(e => {"
        "  const id = e.getAttribute('data-markdown-editor-id');"
        "  return id ? window.cmBridge.getText(id) : null;"
        "})",
    )


def block_with_value(page: Page, value: str) -> Locator:
    values = block_values(page)
    if value not in values:
        raise AssertionError(f"no block with text {value!r}, blocks are {values}")
    return page.locator(BLOCKS).nth(values.index(value))


def wait_for_value_in_blocks(page: Page, value: str, timeout_secs: float = None) -> list[str]:
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    """Polls until some block has exactly `value`. Returns the last list of
    block texts either way, so the caller can assert and print it."""
    deadline = time.time() + timeout_secs
    values = block_values(page)
    while time.time() < deadline and value not in values:
        time.sleep(0.1)
        values = block_values(page)
    return values


def _editor_id(block: Locator) -> str:
    eid = block.get_attribute("data-markdown-editor-id")
    if not eid:
        raise AssertionError(
            "block wrapper has no data-markdown-editor-id attribute — "
            "helpers can't talk to CodeMirror without it"
        )
    return eid


def select_range(block: Locator, start: int, end: int) -> None:
    """Set the CodeMirror selection to [start, end) (UTF-16 offsets) and focus
    without moving the caret. Uses the bridge directly so the browser's DOM
    selection doesn't fight CodeMirror's own state."""
    eid = _editor_id(block)
    block.page.evaluate(
        "([id, a, b]) => { window.cmBridge.setSelection(id, a, b); "
        "window.cmBridge.focusKeepCaret(id); }",
        [eid, start, end],
    )


def caret_to_end(block: Locator) -> None:
    eid = _editor_id(block)
    block.page.evaluate(
        "(id) => { const n = window.cmBridge.getText(id).length; "
        "window.cmBridge.setSelection(id, n, n); "
        "window.cmBridge.focusKeepCaret(id); }",
        eid,
    )


def caret_position(block: Locator) -> int:
    """Current head position (UTF-16 offset) in the block's editor."""
    eid = _editor_id(block)
    return int(
        block.page.evaluate(
            "(id) => window.cmBridge.getSelection(id)[1]", eid
        )
    )


def caret_to(block: Locator, pos: int) -> None:
    """Place the caret at `pos` (UTF-16 offset) and focus."""
    eid = _editor_id(block)
    block.page.evaluate(
        "([id, n]) => { window.cmBridge.setSelection(id, n, n); "
        "window.cmBridge.focusKeepCaret(id); }",
        [eid, pos],
    )
