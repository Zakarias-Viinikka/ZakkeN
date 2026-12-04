"""Step-1 smoke test: proves the orchestrator hands the tester everything
it needs to reach the web app and the world db. Android checks live in
test_000_hard_rules later; this file exists only so `c r` has something
to run while the rest is being built."""

from support.db import list_tables


def test_the_web_app_is_reachable_and_the_world_db_exists(web_app):
    from playwright.sync_api import expect

    expect(web_app.locator("body")).to_be_visible()
    tables = list_tables()
    assert "pages" in tables, f"world db has no pages table: {tables}"
