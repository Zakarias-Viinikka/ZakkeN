"""How long the web client takes to open a page.

Same question test_009 asks of Android: from the click on a page title to the
page being fully editable (every block's CodeMirror mounted), how much time
passes. If web is fast (tens of ms), the slowness Android shows is Android-
specific; if web is slow too, the load path itself is the problem, not the
WebView-per-block choice.

Measured twice: the seeded "Grocery list" (6 blocks), then the same page
grown to 15 blocks. The difference between the two separates a fixed cost
from a per-block cost. This is a diagnostic, not a regression test: nothing
here fails on speed, it prints numbers.

The clock is `performance.now()` inside the browser, so no Playwright round
trip sits inside the number. Two milestones:
  - `blocks_at`: the block wrappers `div.ps-content` are in the DOM (Leptos
    rendered the blocks state that load_offline populated). No editor text
    is on screen yet.
  - `editors_at`: every block's CodeMirror has been mounted inside its
    wrapper, so the page is fully usable.
"""

import time

from playwright.sync_api import expect

from support import speed
from support.blocks import (
    BLOCKS,
    block_with_value,
    caret_to_end,
    open_page_from_menu,
    report_js_errors_on_failure,
    watch_js_errors,
)
from support.fresh_world import fresh_world_with_three_pages
from support.narrate import announce_result, say_both
from support.timeouts import ms

SEED_PAGE_TITLE = "Grocery list"
SEED_BLOCK_COUNT = 6
BIG_BLOCK_COUNT = 80

# pytest swallows a passing test's stdout, so the numbers also go to this file,
# one line per milestone, appended across runs. Nothing else writes it.
LOG_PATH = "/home/zakke/ProgStuff/ZakkeN/load_speed.log"


def _log(line):
    print(line)
    with open(LOG_PATH, "a") as f:
        f.write(line + "\n")

# Runs before the click on the page title.
#
# Times the FIRST block, not all of them. What a person feels when a page opens
# is the top of it becoming readable and typable; blocks further down can arrive
# while they read. Waiting for all n blocks measures the whole page's cost,
# which is a different number and, on a long page, a number nothing is waiting
# for.
#
#   first_block_at   first block wrapper is in the DOM
#   first_editor_at  that block's CodeMirror is mounted, so it can be typed into
#   blocks_at        every block wrapper is in the DOM (for comparison)
#   editors_built    how many blocks have an editor when the first one is ready
INSTALL_OBSERVER_JS = f"""
(n) => {{
  const BLOCKS = '{BLOCKS}';
  window.__web_load = {{
    start: performance.now(), first_block_at: null, first_editor_at: null,
    blocks_at: null, editors_built: null, n: n
  }};
  const check = () => {{
    const els = Array.from(document.querySelectorAll(BLOCKS));
    if (els.length === 0) return false;
    if (window.__web_load.first_block_at === null) {{
      window.__web_load.first_block_at = performance.now() - window.__web_load.start;
    }}
    if (els.length === n && window.__web_load.blocks_at === null) {{
      window.__web_load.blocks_at = performance.now() - window.__web_load.start;
    }}
    let built = 0;
    for (const e of els) if (e.querySelector('.cm-editor')) built++;
    window.__web_load.editors_built = built;
    if (els[0].querySelector('.cm-editor') && window.__web_load.first_editor_at === null) {{
      window.__web_load.first_editor_at = performance.now() - window.__web_load.start;
      return true;
    }}
    return false;
  }};
  const obs = new MutationObserver(() => {{ if (check()) obs.disconnect(); }});
  obs.observe(document.body, {{ childList: true, subtree: true }});
  check();
  return true;
}}
"""


def _measure_open(brave, title, expected_blocks, label):
    """Click into `title`'s page and report how long it took. Leaves the
    browser on /Menu when done."""
    button = brave.locator("button.title_button", has_text=title)
    expect(button).to_have_count(1, timeout=ms())

    brave.evaluate(INSTALL_OBSERVER_JS, expected_blocks)
    button.click()

    brave.wait_for_function(
        "() => window.__web_load && window.__web_load.first_editor_at !== null",
        timeout=5000,
    )
    timing = brave.evaluate("window.__web_load")
    first_block = timing["first_block_at"] if timing["first_block_at"] is not None else -1.0
    first_editor = timing["first_editor_at"] if timing["first_editor_at"] is not None else -1.0
    blocks_at = timing["blocks_at"] if timing["blocks_at"] is not None else -1.0

    _log(
        f"[{time.strftime('%Y-%m-%d %H:%M:%S')}] web {label} blocks={timing['n']} "
        f"first_block={first_block:.1f} ms first_editor={first_editor:.1f} ms "
        f"all_blocks_in_dom={blocks_at:.1f} ms editors_built={timing['editors_built']}"
    )

    # Leave the page. A short settle so any pending batcher flush commits
    # before the next open reads the mirror.
    speed.sleep(0.3)
    brave.evaluate("window.dispatchEvent(new CustomEvent('navigate', { detail: '/Menu' }))")
    expect(button).to_be_visible(timeout=ms())
    return timing


def _grow_page_to(brave, title, from_blocks, to_blocks):
    """Add (to_blocks - from_blocks) blocks by typing "x" + Enter at the end of
    one body block. Ends on /Menu."""
    open_page_from_menu(brave, title, from_blocks)
    target = block_with_value(brave, "Milk")
    caret_to_end(target)
    for _ in range(to_blocks - from_blocks):
        brave.keyboard.type("x")
        brave.keyboard.press("Enter")
    # The batcher debounce is 500 ms; wait past it so the last edits are in
    # the mirror before the page is left.
    speed.sleep(1.0)
    brave.evaluate("window.dispatchEvent(new CustomEvent('navigate', { detail: '/Menu' }))")
    expect(brave.locator("button.title_button", has_text=title)).to_have_count(1, timeout=ms())


def test_web_page_load_speed(two_browser_stage):
    stage = two_browser_stage
    errors = watch_js_errors(stage.brave)

    with announce_result(stage), report_js_errors_on_failure(errors):
        brave = stage.brave
        fresh_world_with_three_pages(stage)

        say_both(stage, f"opening {SEED_PAGE_TITLE} at {SEED_BLOCK_COUNT} blocks")
        small = _measure_open(brave, SEED_PAGE_TITLE, SEED_BLOCK_COUNT, "small")

        say_both(stage, f"growing {SEED_PAGE_TITLE} to {BIG_BLOCK_COUNT} blocks")
        _grow_page_to(brave, SEED_PAGE_TITLE, SEED_BLOCK_COUNT, BIG_BLOCK_COUNT)

        say_both(stage, f"opening {SEED_PAGE_TITLE} at {BIG_BLOCK_COUNT} blocks")
        big = _measure_open(brave, SEED_PAGE_TITLE, BIG_BLOCK_COUNT, "big")

        _log(
            f"[{time.strftime('%Y-%m-%d %H:%M:%S')}] web SUMMARY "
            f"first_block={{'small': {small['first_block_at'] or -1:.0f}, "
            f"'big': {big['first_block_at'] or -1:.0f}}} "
            f"first_editor={{'small': {small['first_editor_at'] or -1:.0f}, "
            f"'big': {big['first_editor_at'] or -1:.0f}}} "
            f"all_blocks_in_dom={{'small': {small['blocks_at'] or -1:.0f}, "
            f"'big': {big['blocks_at'] or -1:.0f}}}"
        )

    stage.close()
