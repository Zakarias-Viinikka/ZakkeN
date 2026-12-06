"""Adopting the server onto this client's dataset.

Brave and Edge both start with the three seed pages. Brave disables one of
them from the menu, then "wipe server and adopt me" empties the server and
sends all of Brave's pages up as CreateNewPage letters, plus a DisablePage
letter for the disabled one. The reload that follows is what pulls the same
pages back down.

Both halves are asserted, because each can fail on its own: the server must
end up with exactly Brave's page ids and disabled flags, and Brave must end
up with them again rather than an empty menu. The disabled page is the
interesting one - it is hidden from the menu, so only the db read can prove
it made the trip.
"""

from support.blocks import report_js_errors_on_failure, watch_js_errors
from support.client_db import read_client_state, wait_until_page_ids
from support.db import query, wait_until_server_has_pages, wait_until_server_page_is_disabled
from support.fresh_world import SEED_TITLES, fresh_world_with_three_pages
from support.menu import disable_page_by_title
from support.narrate import announce_result, say_both
from support.popup import assert_no_error_popups
from support.test_events import wipe_server_and_adopt_me

SEEDED_PAGE_COUNT = 3

# After the reload, logging in, re-registering (the wipe took the user with
# it) and the bootstrap pull all happen before the pages reappear, which is
# more than the default budget covers.
BOOTSTRAP_SECS = 10.0


def test_adopt_me_round_trip(two_browser_stage):
    stage = two_browser_stage
    brave = stage.brave
    brave_errors = watch_js_errors(brave)

    with announce_result(stage), report_js_errors_on_failure(brave_errors, []):
        say_both(stage, "Setup 1/3: three pages on both clients and on the server")
        fresh_world_with_three_pages(stage)

        say_both(stage, "Setup 2/3: Brave hides one of them")
        disable_page_by_title(brave, SEED_TITLES[2])

        local = read_client_state(brave)
        local_flags = {p["page_id"]: p["page_is_disabled"] for p in local["pages"]}
        assert len(local_flags) == SEEDED_PAGE_COUNT, (
            f"Brave has {len(local_flags)} pages, wanted {SEEDED_PAGE_COUNT}: "
            f"{local_flags}"
        )
        assert sorted(local_flags.values()) == ["false", "false", "true"], (
            f"Brave's pages came out as {local_flags}, wanted two 'false' and "
            "one 'true'"
        )

        disabled_id = next(pid for pid, flag in local_flags.items() if flag == "true")
        wait_until_server_page_is_disabled(disabled_id)

        say_both(stage, "Setup 3/3: Brave wipes the server and pushes its three pages up")
        wipe_server_and_adopt_me(brave)
        wait_until_server_has_pages(SEEDED_PAGE_COUNT)

        server_flags = dict(query("SELECT page_id, page_is_disabled FROM pages"))
        assert server_flags == local_flags, (
            f"the server holds {server_flags}, wanted what Brave had: {local_flags}"
        )

        say_both(stage, "Step 1/2: Brave reloads, which is what pulls the pages back down")
        brave.reload()
        wait_until_page_ids(brave, sorted(local_flags), timeout_secs=BOOTSTRAP_SECS)

        say_both(stage, "Step 2/2: Brave has its three pages again, hidden one included")
        after = read_client_state(brave)
        after_flags = {p["page_id"]: p["page_is_disabled"] for p in after["pages"]}
        assert after_flags == local_flags, (
            f"after the reload Brave has {after_flags}, wanted {local_flags}"
        )

        assert_no_error_popups(brave)
    stage.close()