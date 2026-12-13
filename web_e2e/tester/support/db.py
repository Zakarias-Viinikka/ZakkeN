import sqlite3


DB_PATH = "/tmp/zakken_e2e_world.sqlite"


def get_path() -> str:
    return DB_PATH


def connect_readonly() -> sqlite3.Connection:
    return sqlite3.connect(f"file:{DB_PATH}?mode=ro", uri=True)


def list_tables() -> list[str]:
    import os
    print(f"db path: {DB_PATH}")
    print(f"db size: {os.path.getsize(DB_PATH) if os.path.exists(DB_PATH) else 'missing'}")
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
    import time
    deadline = time.time() + timeout_secs
    while time.time() < deadline:
        rows = query("SELECT page_id FROM pages")
        if len(rows) == count:
            return
        time.sleep(0.2)
    rows = query("SELECT page_id FROM pages")
    raise AssertionError(f"server pages count is {len(rows)}, wanted {count}")

def wait_until_server_page_is_disabled(page_id: str, timeout_secs: float = None) -> None:
    """Polls until the server's row for `page_id` reads page_is_disabled
    'true'. The client sends the disable as a love letter, so the row only
    flips after the batch reaches the server."""
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    import time
    deadline = time.time() + timeout_secs
    seen = "missing"
    while time.time() < deadline:
        rows = query("SELECT page_is_disabled FROM pages WHERE page_id = ?", (page_id,))
        if rows:
            seen = rows[0][0]
            if seen == "true":
                return
        time.sleep(0.1)
    raise AssertionError(
        f"server still has page_is_disabled = {seen!r} for {page_id}, wanted 'true'"
    )

def wait_until_server_page_is_enabled(page_id: str, timeout_secs: float = None) -> None:
    """The mirror of wait_until_server_page_is_disabled: polls until the
    server's row for `page_id` reads 'false' again."""
    if timeout_secs is None:
        from support.timeouts import secs as default_secs
        timeout_secs = default_secs()
    import time
    deadline = time.time() + timeout_secs
    seen = "missing"
    while time.time() < deadline:
        rows = query("SELECT page_is_disabled FROM pages WHERE page_id = ?", (page_id,))
        if rows:
            seen = rows[0][0]
            if seen == "false":
                return
        time.sleep(0.1)
    raise AssertionError(
        f"server still has page_is_disabled = {seen!r} for {page_id}, wanted 'false'"
    )


def e2e_server_downloads() -> str:
    """The test server's own Downloads folder. The orchestrator starts the
    server with HOME=/tmp/zakken_e2e_home, so exports land here instead of
    the human's real folder. Named without a `test_` prefix so pytest does
    not collect it as a test."""
    return "/tmp/zakken_e2e_home/Downloads"


def list_export_zips_in_test_home() -> list[str]:
    import os
    folder = e2e_server_downloads()
    if not os.path.isdir(folder):
        return []
    return sorted(
        name for name in os.listdir(folder) if name.startswith("zakken_export_")
    )
