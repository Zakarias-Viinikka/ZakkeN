"""Read-only access to the orchestrator's world db. The path comes from
the orchestrator as E2E_DB_PATH; there is no default in the tester, so a
missing env var fails loudly instead of quietly reading a stale file."""

import os
import sqlite3
import time


def get_path() -> str:
    path = os.environ.get("E2E_DB_PATH")
    if not path:
        raise AssertionError(
            "E2E_DB_PATH is not set. The tester is meant to be launched by the orchestrator."
        )
    return path


def connect_readonly() -> sqlite3.Connection:
    return sqlite3.connect(f"file:{get_path()}?mode=ro", uri=True)


def list_tables() -> list[str]:
    conn = connect_readonly()
    try:
        cursor = conn.execute(
            "SELECT name FROM sqlite_master WHERE type='table' ORDER BY name"
        )
        return [row[0] for row in cursor.fetchall()]
    finally:
        conn.close()


def query(sql: str, params: tuple = ()) -> list[tuple]:
    conn = connect_readonly()
    try:
        return conn.execute(sql, params).fetchall()
    finally:
        conn.close()


def wait_until_server_has_pages(count: int, timeout_secs: float = None) -> None:
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    deadline = time.time() + timeout_secs
    while time.time() < deadline:
        rows = query("SELECT page_id FROM pages")
        if len(rows) == count:
            return
        time.sleep(0.2)
    rows = query("SELECT page_id FROM pages")
    raise AssertionError(f"server pages count is {len(rows)}, wanted {count}")
