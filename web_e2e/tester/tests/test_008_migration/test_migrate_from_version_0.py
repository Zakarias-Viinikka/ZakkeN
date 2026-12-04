"""Web schema version 3: pages.page_status (a yrs blob) becomes
page_is_disabled (text).

There is no way to reach an old db through the app, because a fresh web db
is created at the current version. So `reset_to_version_0` drops every
table, rebuilds the version0 schema and writes three rows by hand in the
old shape: two with an empty page_status blob, one with a blob that marks
the page deleted. The reload after that is what runs the migration chain,
so this goes through the same entry point a real old db does.

The read is the proof. `read_client_state` asks for `page_is_disabled` and
requires it to be text, so a db that was not migrated fails the read
instead of quietly passing.
"""
import os
import re

from support.blocks import report_js_errors_on_failure, watch_js_errors
from support.client_db import read_client_state
from support.narrate import announce_result, say_both
from support.popup import assert_no_error_popups
from support.setup_page import bring_up_registered
from support.test_events import reset_to_version_0
from support.timeouts import ms

SEEDED_PAGE_COUNT = 3


def test_migrates_the_seeded_version_0_pages(two_browser_stage):
    stage = two_browser_stage
    brave = stage.brave
    port = int(os.environ["SERVER_PORT"])
    brave_errors = watch_js_errors(brave)

    with announce_result(stage), report_js_errors_on_failure(brave_errors, []):
        say_both(stage, "Setup 1/2: wiping the local db and rebuilding it as version 0")
        reset_to_version_0(brave)
        # The wipe takes the registered user with it, so the reload always
        # lands on /setup. Waiting for it is also the wait for the migration.
        brave.wait_for_url(re.compile(r"/setup$"), timeout=ms())

        say_both(stage, "Setup 2/2: registering again on the migrated db")
        bring_up_registered(brave, port, "e2e_brave")

        say_both(stage, "Step 1/1: the two active pages are enabled, the deleted one is disabled")
        state = read_client_state(brave)
        pages = state["pages"]
        assert len(pages) == SEEDED_PAGE_COUNT, (
            f"the migrated db has {len(pages)} pages, wanted {SEEDED_PAGE_COUNT}: {pages}"
        )
        flags = sorted(page["page_is_disabled"] for page in pages)
        assert flags == ["false", "false", "true"], (
            f"page_is_disabled came out as {flags}, wanted two 'false' and one 'true': {pages}"
        )

        assert_no_error_popups(brave)
    stage.close()
