"""Merged sync module: lifecycle, push, receive seeded pages, and wipe reset register."""

from support import world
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

    # Teardown cleanup assertions from old 001
    android.stop()
    assert adb.run_as("ls files/server_url_override", check=False) == ""
    assert f"tcp:{android.server_port}" not in adb.list_reverses()
    assert adb.shell("pidof z.zndroid", check=False) == ""
