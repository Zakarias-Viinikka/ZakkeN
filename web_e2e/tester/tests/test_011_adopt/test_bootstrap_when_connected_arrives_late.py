"""REPRO, expected to fail until the bootstrap is retried.

The bootstrap that refills an empty local db asks "may sync run?" and gets
no when the connection state has not settled to `Connected` yet. Nothing
asks again once it does, so the client stays empty while looking healthy.

Real life produced that ordering by luck: after "wipe server and adopt me"
the client reloaded, logged in, pulled its letters, and never asked for its
pages. This test produces the same ordering on purpose. `set_delayed_connected`
pushes the move to `Connected` 500ms past the point where the reconnect
handler runs.

Passing this test means the client got its pages back anyway - which is what
a retry would do. Until then the failure is the bug, not the test.
"""

from support.blocks import report_js_errors_on_failure, watch_js_errors
from support.client_db import read_client_state, wait_until_page_ids
from support.db import wait_until_server_has_pages
from support.fresh_world import fresh_world_with_three_pages
from support.narrate import announce_result, say_both
from support.read_conn_state import wait_for_conn_state
from support.test_events import set_delayed_connected, wipe_server_and_adopt_me

SEEDED_PAGE_COUNT = 3

# Login, re-registering and the delayed `Connected` all happen after the
# reload, so the pages have more than the default budget to reappear.
BOOTSTRAP_SECS = 10.0


def test_bootstrap_when_connected_arrives_late(two_browser_stage, brave):
    stage = two_browser_stage
    brave_errors = watch_js_errors(brave)

    with announce_result(stage), report_js_errors_on_failure(brave_errors, []):
        say_both(stage, "Setup 1/2: three pages on Brave and on the server")
        fresh_world_with_three_pages(stage)

        before = read_client_state(brave)
        before_ids = sorted(p["page_id"] for p in before["pages"])
        assert len(before_ids) == SEEDED_PAGE_COUNT, (
            f"Brave has {len(before_ids)} pages before the adopt, wanted "
            f"{SEEDED_PAGE_COUNT}: {before_ids}"
        )

        say_both(stage, "Setup 2/2: Brave adopts the server, with Connected forced to arrive late")
        set_delayed_connected(brave)
        wipe_server_and_adopt_me(brave)
        wait_until_server_has_pages(SEEDED_PAGE_COUNT)

        say_both(stage, "Step 1/2: Brave reloads and settles on Connected")
        brave.reload()
        wait_for_conn_state(brave, ("Connected",))

        say_both(stage, "Step 2/2: Brave must have its pages back, which a retry would give it")
        wait_until_page_ids(brave, before_ids, timeout_secs=BOOTSTRAP_SECS)

        # The key outlives the context now that contexts are shared across
        # tests; clear it so the next test logs in without the delay.
        brave.evaluate("localStorage.removeItem('repro_delayed_connected')")
