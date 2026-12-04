"""The debug command bus: the tester's way to ask the app about its own
state. Proves the receiver answers, that a reply round-trips, and that the
read commands agree with what the UI is showing.

These are the first tests that use `android.cmd`. If ping fails here, the
receiver is not registered or the installed APK predates it."""

from support import world
from support.android import logcat, ui


def _nav_ready():
    if not ui.wait_text(ui.NEW_PAGE_BUTTON):
        raise AssertionError(
            f"the Android nav never became ready. On screen: {ui.current_texts()[:20]}"
        )


def test_ping_lists_the_commands_this_build_has(web_app, android):
    world.reset_world(web_app, android)
    android.fresh_start()
    _nav_ready()

    data = android.cmd("ping")

    assert data["contract"] == 2, f"unexpected contract number: {data}"
    commands = data["commands"]
    for name in (
        "ping",
        "pages",
        "blocks",
        "focus_block",
        "run_steps",
        "await_page_ready",
        "await_block_text",
        "editor_state",
        "kv",
    ):
        assert name in commands, f"ping does not list {name!r}. Reported: {commands}"


def test_pages_and_blocks_match_what_the_nav_shows(web_app, android):
    world.reset_world(web_app, android)
    android.fresh_start()
    _nav_ready()

    ui.create_page("AI bus one")

    pages = android.pages()
    match = [p for p in pages if p["title"] == "AI bus one"]
    assert match, f"the created page is not in android.pages(). Got: {pages}"
    page_id = match[0]["page_id"]
    assert match[0]["disabled"] is False

    blocks = android.blocks(page_id)
    titles = [b for b in blocks if b["is_title"]]
    bodies = [b for b in blocks if not b["is_title"]]
    assert len(titles) == 1, f"expected exactly one title block, got {blocks}"
    assert titles[0]["text"] == "AI bus one"
    assert bodies, f"a newly created page has no body block: {blocks}"

    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"


def test_kv_round_trip(web_app, android):
    world.reset_world(web_app, android)
    android.fresh_start()
    _nav_ready()

    key = "e2e_kv_round_trip"
    android.kv_set(key, "hello world")
    assert android.kv_get(key) == "hello world"

    android.kv_set(key, "changed")
    assert android.kv_get(key) == "changed"

    assert not logcat.popups(), f"the app showed popups: {logcat.popups()[:3]}"
