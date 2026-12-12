"""How long Android takes to open a page, measured inside the app.

The clock starts in ViewPage's load coroutine and stops when the FIRST block's
editor reports ready, so no adb round trip sits inside the number and the total
means "the top of the page is typable". A small page and a big one are opened
twice each: the first open after a fresh start is the cold one, the second is
warm. Two sizes separate fixed cost from per-block cost.

The owner picked 500 ms on the emulator as the acceptable line. Every measured
value is printed before the assertion, so a failing run still says where the
time went.
"""

import time

from support.android.app import key_step, type_step

ACCEPTABLE_MS = 500

# pytest swallows a passing test's stdout, so the numbers also go to this file,
# one line per milestone, appended across runs. Nothing else writes it.
LOG_PATH = "/home/zakke/ProgStuff/ZakkeN/load_speed.log"


def _log(line):
    print(line)
    with open(LOG_PATH, "a") as f:
        f.write(line + "\n")

# Body blocks the big page gets. One WebView per block, so this is the number
# that decides whether load cost scales with block count.
BIG_BODY_BLOCKS = 40

# Building the big page types into every block it creates, one JS call each.
BUILD_BUDGET_SECS = 120.0


def _build_big_page(android, title, body_blocks):
    """Create a page with body_blocks body blocks, then go back to the menu.

    Its own first open is not measured; it is the cost of filling the page.
    """
    page_id = android.create_page(title)
    android.open_page(page_id)
    steps = []
    for i in range(body_blocks):
        steps.append(key_step("Enter", row=-1))
        steps.append(type_step(f"line {i}", row=-1))
    android.run_steps(steps, page_id=page_id, _timeout=BUILD_BUDGET_SECS)
    android.go_back()
    return page_id


def _open_and_record(android, page_id, label):
    started = time.time()
    android.open_page(page_id)
    wall_ms = int((time.time() - started) * 1000)
    record = android.wait_for_page_load_timing(page_id)
    android.go_back()
    _log(
        f"[{time.strftime('%Y-%m-%d %H:%M:%S')}] android {label} page={page_id} "
        f"total={record['total_ms']} ms blocks={record['block_count']} "
        f"adb_round_trip={wall_ms} ms"
    )
    for mark in record["marks"]:
        _log(f"    android {label} {mark['name']}: {mark['ms']} ms")
    return record


def test_page_load_speed(web_app, clean_world):
    android = clean_world
    android.fresh_start()
    android.wait_until_connected()
    android.require("create_page", "open_page", "go_back", "run_steps", "page_load_timing")

    small = android.create_page("Load speed small")
    small_cold = _open_and_record(android, small, "small cold")
    small_warm = _open_and_record(android, small, "small warm")

    big = _build_big_page(android, "Load speed big", BIG_BODY_BLOCKS)
    big_cold = _open_and_record(android, big, "big cold")
    big_warm = _open_and_record(android, big, "big warm")

    measured = {
        "small cold": small_cold,
        "small warm": small_warm,
        "big cold": big_cold,
        "big warm": big_warm,
    }
    totals = {name: record["total_ms"] for name, record in measured.items()}
    _log(
        f"[{time.strftime('%Y-%m-%d %H:%M:%S')}] android SUMMARY totals_ms={totals} "
        f"line={ACCEPTABLE_MS}"
    )

    over = {name: total for name, total in totals.items() if total > ACCEPTABLE_MS}
    assert not over, (
        f"page load over the {ACCEPTABLE_MS} ms line on {over} of {totals}; "
        "see the per-milestone lines above"
    )
