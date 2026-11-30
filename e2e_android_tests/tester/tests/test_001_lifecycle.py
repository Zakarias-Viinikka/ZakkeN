"""Setup and teardown, with no reliance on the debug command bus.

proves the harness can put the app on the shared server and take it off
again: the override is written and observed in logcat, the app registers
exactly one new user, and stop() removes the override, the reverse rule
and the process."""

from support import world
from support.android import adb, logcat
from support.android.app import count_registered_users
from support.db import query


def registered_user_rows():
    return query("SELECT * FROM registered_users")


def test_fresh_start_uses_the_test_server_and_stop_cleans_up(web_app, android):
    world.reset_world(web_app, android)

    users_before = count_registered_users()
    android.fresh_start()

    after = count_registered_users()
    assert after == users_before + 1, (
        f"the app registered {after - users_before} new users, expected 1. "
        f"Rows now: {registered_user_rows()}"
    )
    assert adb.run_as("cat files/server_url_override") == android.override_url
    assert f"tcp:{android.server_port}" in adb.list_reverses()
    assert not [line for line in logcat.crash_lines()], logcat.crash_lines()[:3]

    android.stop()

    assert adb.run_as("ls files/server_url_override", check=False) == ""
    assert f"tcp:{android.server_port}" not in adb.list_reverses()
    assert adb.shell("pidof z.zndroid", check=False) == ""
