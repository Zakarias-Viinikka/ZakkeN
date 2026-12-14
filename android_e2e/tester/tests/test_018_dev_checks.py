"""The in-app dev checks, run through the bus instead of tapping Dev Tools.

`run_dev_check` runs the same `DevCheckRegistry` entries the Dev Tools page
runs, one by one, and answers with each one's status and message. With no id
it runs them all; with an id it runs that one.

This is where the group rules get their headless coverage: `ops.group_rules` is
the pure `group_structure.kt` assertions (spans, caret eligibility, emptied
check, visuals, balance), no DB involved. The rest is the same set Dev Tools
has always had, so a failure here says the app's own checks are unhappy rather
than anything about the bus.
"""


def test_dev_checks_all_pass(clean_world):
    android = clean_world
    android.fresh_start()
    android.wait_until_connected()
    android.require("run_dev_check")

    print("### 1/2 one check by id")
    one = android.cmd("run_dev_check", id="ops.group_rules", _timeout=20.0)
    results = one["results"]
    assert len(results) == 1, f"asked for one check, got {results}"
    assert results[0]["id"] == "ops.group_rules", f"wrong check came back: {results[0]}"
    assert results[0]["status"] == "PASS", (
        f"ops.group_rules: {results[0]['status']}: {results[0]['message']}"
    )

    print("### 2/2 all of them")
    all_checks = android.cmd("run_dev_check", _timeout=60.0)["results"]
    ids = [r["id"] for r in all_checks]
    assert "ops.group_rules" in ids, f"ops.group_rules is not registered; ids: {ids}"

    failed = [r for r in all_checks if r["status"] == "FAIL"]
    assert not failed, "; ".join(
        f"{r['id']}: {r['message']}" for r in failed
    )
    # Two checks skip on a clean world and that is their normal answer:
    # client_vs_server is reserved (`SKIP - NOT IMPLEMENTED`) and outbox.replay
    # skips when there is no CreateNewPage genesis letter to replay from.
    skipped = [r["id"] for r in all_checks if r["status"] == "SKIP"]
    allowed = {"client_vs_server", "outbox.replay"}
    assert set(skipped) <= allowed, f"unexpected skips: {sorted(set(skipped) - allowed)}"
