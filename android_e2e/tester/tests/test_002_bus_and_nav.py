"""Merged bus and nav module: command bus, ping, create_page, rename_page, and approved ui check."""

from support import world
from support.android import adb, logcat


def test_bus_and_nav_merged_phases(web_app, clean_world):
    android = clean_world
    android.fresh_start()
    android.wait_until_connected()

    # Phase 1: ping / contract
    print("### PHASE ping_and_contract")
    data = android.cmd("ping")
    assert data["contract"] == 2
    commands = data["commands"]
    for name in ("ping", "pages", "blocks", "focus_block", "run_steps", "create_page", "rename_page", "nav_state", "open_page", "go_back", "await_pages"):
        assert name in commands, f"missing {name} in {commands}"

    # Phase 2: create_page
    print("### PHASE create_page")
    page_id = android.create_page("AI bus one")
    pages = android.pages()
    match = [p for p in pages if p["page_id"] == page_id]
    assert match, f"created page {page_id} not in pages()"
    assert match[0]["title"] == "AI bus one"
    assert match[0]["disabled"] is False

    blocks = android.blocks(page_id)
    titles = [b for b in blocks if b["is_title"]]
    assert len(titles) == 1
    assert titles[0]["text"] == "AI bus one"

    # Phase 3: kv round trip
    print("### PHASE kv_round_trip")
    key = "e2e_kv_round_trip"
    android.kv_set(key, "hello world")
    assert android.kv_get(key) == "hello world"

    # Phase 4: rename_page & await_pages
    print("### PHASE rename_page")
    android.rename_page(page_id, "AI bus renamed")
    android.await_pages(present=["AI bus renamed"], absent=["AI bus one"])

    # Phase 5: LAST phase - approved screen check (single uiautomator dump)
    print("### PHASE approved_ui_dump")
    root = adb.approved_ui_dump()
    titles_on_screen = []
    for node in root.iter("node"):
        t = node.get("text") or node.get("content-desc")
        if t:
            titles_on_screen.append(t)
    
    menu_pages = android.pages()
    data_titles = [p["title"] for p in menu_pages]
    for dt in data_titles:
        assert dt in titles_on_screen, f"data title {dt!r} not found on screen: {titles_on_screen}"
    assert "AI bus one" not in titles_on_screen, "old title 'AI bus one' still visible on screen after rename"

    assert not logcat.popups(), f"popups: {logcat.popups()[:3]}"
