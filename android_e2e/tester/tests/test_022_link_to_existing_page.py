"""A link made with "link to existing page" opens that page when tapped.

On the phone the picker wrote [[Title|id]], so a tap read the page's title as
a command and showed "unknown link command".
"""

import time

from support.android import logcat

TARGET_TITLE = "Menu target"
SOURCE_TITLE = "Links to target"


def test_link_to_existing_page_opens_it(android):
    android.fresh_start()
    android.wait_until_connected()
    android.clear_logcat()

    target_id = android.create_page(TARGET_TITLE)
    page_id = android.create_page(SOURCE_TITLE)
    android.open_page(page_id)
    android.await_page_ready(page_id)

    block_id = next(b["block_id"] for b in android.blocks(page_id) if not b["is_title"])
    android.link_to_existing_page(page_id, block_id, target_id)

    deadline = time.time() + 3.0
    while not android.wikilink_labels(block_id):
        assert time.time() < deadline, "the link was never drawn"
        time.sleep(0.05)

    android.tap(block_id, 0.5)
    try:
        android.await_page_ready(target_id)
    except AssertionError as e:
        raise AssertionError(
            f"tapping the link did not open the target page. popups: {logcat.popups()[:3]}"
        ) from e

    assert not logcat.popups(), f"popups: {logcat.popups()[:3]}"