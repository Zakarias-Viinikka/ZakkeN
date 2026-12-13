"""Merged sync module: lifecycle, push, receive seeded pages, and wipe reset register."""

from support import web_blocks, world
from support.android import adb, logcat
from support.android.app import count_registered_users
from support.db import query
from support.narrate import say


def test_sync_merged_phases(web_app, clean_world):
    android = clean_world

    # Phase 1: push (old 003)
    print("### PHASE push")
    say(web_app, "Phase push: fresh start and seeding")
    users_before = count_registered_users()
    android.fresh_start()

    after = count_registered_users()
    assert after == users_before + 1, f"push: registered {after - users_before} users, expected 1"
    assert adb.run_as("cat files/server_url_override") == android.override_url
    assert f"tcp:{android.server_port}" in adb.list_reverses()
    assert not logcat.crash_lines(), logcat.crash_lines()[:3]

    android.wait_until_connected()
    world.seed_three_pages(web_app)
    android.await_pages(present=world.SEED_TITLES)

    # Phase 2: receive (old 002)
    print("### PHASE receive")
    say(web_app, "Phase receive: fresh start with no wipe against populated server")
    android.fresh_start()
    android.wait_until_connected()
    android.await_pages(present=world.SEED_TITLES)

    # Phase 3: wipe (old 004)
    print("### PHASE wipe")
    say(web_app, "Phase wipe: server wipe under live Android, then restart")
    world.wipe_server_under_live_android(web_app, android)
    android.fresh_start()
    android.wait_until_connected()
    world.seed_three_pages(web_app)
    android.await_pages(present=world.SEED_TITLES)

    # Phase 4: a web edit to a page Android already has open
    print("### PHASE open_page_web_edit")
    say(web_app, "Phase open_page_web_edit: Android opens Grocery list, web edits it")
    grocery = next(p for p in android.pages() if p["title"] == "Grocery list")
    page_id = grocery["page_id"]
    android.open_page(page_id)
    android.await_page_ready(page_id)

    blocks = android.blocks(page_id)
    assert [b["text"] for b in blocks] == [
        "Grocery list",
        "Milk",
        "Eggs",
        "Bread",
        "Butter",
        "Coffee beans",
    ], f"Android did not receive the seed page intact: {blocks}"
    milk = next(b for b in blocks if b["text"] == "Milk")

    web_blocks.open_page_from_menu(web_app, "Grocery list", len(blocks))
    web_titles = set(web_blocks.block_values(web_app))
    android_titles = {b["text"] for b in blocks}
    assert web_titles == android_titles, (
        f"web and Android disagree before the edit: web {web_titles}, Android {android_titles}"
    )

    letters_before = world.count_letters()
    web_blocks.type_at_end_of_block(web_app, "Milk", " from web")
    world.wait_until_letters_settle(timeout_secs=10.0)
    letters_after = world.count_letters()
    assert letters_after > letters_before, (
        f"the web edit produced no new letter on the server ({letters_before} -> {letters_after})"
    )

    android.await_block_text(page_id, milk["block_id"], "Milk from web", timeout_ms=10000)
    state = android.editor_state(page_id)
    live = next(r for r in state["rows"] if r["block_id"] == milk["block_id"])
    assert live["cm"] == "Milk from web", (
        "the db row caught up but the editor open on the phone still shows "
        f"{live['cm']!r} (shadow={live['shadow']!r} mirror={live['mirror']!r})"
    )

    # Teardown cleanup assertions from old 001
    android.stop()
    assert adb.run_as("ls files/server_url_override", check=False) == ""
    assert f"tcp:{android.server_port}" not in adb.list_reverses()
    assert adb.shell("pidof z.zndroid", check=False) == ""
