"""Export, then import what was exported.

Export writes a zip into the server's Downloads folder and the page lists
what the server found there. Import reads a zip by path, rebuilds the pages
locally and leaves the client in lonewolf.

The round trip is the point: the exported file is the one the import reads
back, so a zip the export gets wrong shows up as pages that don't return.
The local db is emptied between the two so the pages can only come from the
zip, and every page is enabled because export skips disabled ones.

The test server runs with its own HOME, so nothing here touches a zip the
human exported.
"""

import os
import re
import time

from support.blocks import report_js_errors_on_failure, watch_js_errors
from support.client_db import read_client_state, read_titles
from support.db import e2e_server_downloads, list_export_zips_in_test_home
from support.fresh_world import SEED_TITLES, fresh_world_with_three_pages, wait_until_titles
from support.import_export_page import (
    choose_zip_by_name,
    click_export,
    click_import,
    open_import_export,
    wait_for_zip_in_the_picker,
)
from support.narrate import announce_result, say_both
from support.popup import assert_no_error_popups
from support.test_events import reset_everything
from support.timeouts import ms

# The import walks the zip in batches and then rebuilds every page, so it
# needs more than the default budget before the titles are back.
IMPORT_SECS = 15.0


def test_export_then_import(two_browser_stage):
    stage = two_browser_stage
    brave = stage.brave
    port = int(os.environ["SERVER_PORT"])
    brave_errors = watch_js_errors(brave)

    with announce_result(stage), report_js_errors_on_failure(brave_errors, []):
        say_both(stage, "Setup 1/3: three pages on Brave and on the server")
        fresh_world_with_three_pages(stage)

        say_both(stage, "Setup 2/3: open the import/export page and export")
        open_import_export(brave)
        click_export(brave)

        say_both(stage, "Setup 3/3: the exported zip shows up in the picker")
        deadline = time.time() + IMPORT_SECS
        file_name = ""
        while time.time() < deadline and not file_name:
            found = list_export_zips_in_test_home()
            if found:
                file_name = found[-1]
                break
            time.sleep(0.1)
        assert file_name, (
            "the export wrote no zip into the test server's downloads folder "
            f"({e2e_server_downloads()})"
        )
        wait_for_zip_in_the_picker(brave, file_name)

        say_both(stage, "Step 1/4: empty Brave's local db, so pages can only come from the zip")
        reset_everything(brave)
        brave.wait_for_url(re.compile(r"/setup$"), timeout=ms())
        from support.setup_page import bring_up_registered

        bring_up_registered(brave, port, "e2e_brave")
        before = read_client_state(brave)
        assert before["page_count"] == 0, (
            f"Brave still has {before['page_count']} pages after reset: "
            f"{before['pages']}"
        )

        say_both(stage, "Step 2/4: open the page again and pick the exported zip")
        open_import_export(brave)
        wait_for_zip_in_the_picker(brave, file_name)
        choose_zip_by_name(brave, file_name)

        say_both(stage, "Step 3/4: import it")
        click_import(brave)

        say_both(stage, "Step 4/4: the three titles are back, from the zip")
        wait_until_titles(brave, SEED_TITLES, timeout_secs=IMPORT_SECS)
        titles = read_titles(brave)
        for title in SEED_TITLES:
            assert title in titles, f"{title!r} missing after import, saw {titles}"

        after = read_client_state(brave)
        assert after["page_count"] == len(SEED_TITLES), (
            f"Brave has {after['page_count']} pages after importing, wanted "
            f"{len(SEED_TITLES)}"
        )
        assert_no_error_popups(brave)
    stage.close()
