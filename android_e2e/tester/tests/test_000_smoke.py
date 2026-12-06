"""Step-1 smoke test & hard rules static checks."""

import os
import pytest
from support.db import list_tables
from support.android import adb


def test_the_web_app_is_reachable_and_the_world_db_exists(web_app):
    from playwright.sync_api import expect

    expect(web_app.locator("body")).to_be_visible()
    tables = list_tables()
    assert "pages" in tables, f"world db has no pages table: {tables}"


def test_hard_rules_static_analysis():
    tester_dir = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
    
    allowlist_path = os.path.join(tester_dir, "APPROVED_SCREEN_READS.md")
    assert os.path.exists(allowlist_path), "APPROVED_SCREEN_READS.md missing"
    with open(allowlist_path, "r") as f:
        content = f.read()
    assert "Approved by the human" in content, "APPROVED_SCREEN_READS.md lacks approval line"

    with pytest.raises(Exception):
        adb.shell("uiautomator dump /dev/tty")

    forbidden = [
        "screencap", "screenrecord", "exec-out", "exec_out",
        "dumpsys", "input tap", "input swipe", "support.android.ui"
    ]
    
    for root, dirs, files in os.walk(tester_dir):
        for file in files:
            if not file.endswith(".py"):
                continue
            path = os.path.join(root, file)
            with open(path, "r", encoding="utf-8", errors="ignore") as f:
                code = f.read()
            
            rel_path = os.path.relpath(path, tester_dir)
            if rel_path == "tests/test_000_smoke.py":
                continue
            if "reset_world(" in code:
                assert rel_path in ("support/world.py", "conftest.py"), f"reset_world found in forbidden file: {rel_path}"

            if rel_path == "support/android/adb.py":
                continue

            for term in forbidden:
                if term in code:
                    raise AssertionError(f"Forbidden term {term!r} found in tester/{rel_path}")