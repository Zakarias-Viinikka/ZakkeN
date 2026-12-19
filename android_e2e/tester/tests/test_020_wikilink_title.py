"""A [[PageNav|id]] link shows the linked page's title, not the word PageNav.

Typing the raw link syntax into a block should render it as a wikilink whose
label is the target page's title, the way web does. Android never sent the
title map to the editor, so the link stayed labelled "PageNav".
"""

from support.android.app import key_step, type_step
from support.android import logcat

TARGET_TITLE = "Ideas"
PAGE_TITLE = "Link page"


def _body_blocks(android, page_id):
    return [b for b in android.blocks(page_id) if not b["is_title"]]


def _await_wikilink_label(android, block_id, wanted, timeout_secs=3.0):
    """Poll the editor's drawn wikilink label until it is the wanted title.

    Returns the labels seen on the last read, so a failed assert can say what
    the editor actually drew.
    """
    import time

    deadline = time.time() + timeout_secs
    labels = []
    while time.time() < deadline:
        labels = android.wikilink_labels(block_id)
        if wanted in labels:
            return labels
        time.sleep(0.05)
    return labels


def test_wikilink_shows_page_title(clean_world):
    android = clean_world

    # The world is seeded with an Ideas page, so link to that one rather than
    # making a second page with the same title.
    target_id = next(p["page_id"] for p in android.pages() if p["title"] == TARGET_TITLE)
    page_id = android.create_page(PAGE_TITLE)
    android.open_page(page_id)
    android.await_page_ready(page_id)

    blocks = _body_blocks(android, page_id)
    assert blocks, f"page has no body block: {android.blocks(page_id)}"
    block_id = blocks[0]["block_id"]

    link = f"[[PageNav|{target_id}]]"
    result = android.run_steps(
        [type_step(link, row=-1)],
        page_id,
    )
    assert result["settled"], f"typing did not settle: {result}"

    labels = _await_wikilink_label(android, block_id, TARGET_TITLE)
    assert TARGET_TITLE in labels, (
        f"the wikilink drew {labels!r}, expected the target page's title "
        f"{TARGET_TITLE!r} (raw text is {link!r})"
    )
    assert "PageNav" not in labels, (
        f"the wikilink still shows the command name: {labels!r}"
    )

    assert not logcat.popups(), f"popups: {logcat.popups()[:3]}"
