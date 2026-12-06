import os
import pytest
from playwright.sync_api import sync_playwright


@pytest.fixture(scope="session")
def playwright_instance():
    with sync_playwright() as p:
        yield p


@pytest.fixture(scope="session")
def browser(playwright_instance):
    headless = os.environ.get("HEADLESS", "0") == "1"
    b = playwright_instance.chromium.launch(headless=headless)
    yield b
    b.close()


@pytest.fixture(scope="session", autouse=True)
def _lay_out_the_windows(web_app):
    if os.environ.get("HEADLESS", "0") != "1":
        from support import screen_layout
        screen_layout.put_the_browser_on_the_right(web_app)
    yield


@pytest.fixture(scope="session")
def page(browser):
    context = browser.new_context(no_viewport=True)
    context.add_init_script("window.__popups_unclickable__ = true;")
    pg = context.new_page()
    pg.on("load", lambda: print(f"### PAGE LOAD: {pg.url}"))
    pg.on("framenavigated", lambda f: print(f"### NAV: {f.url}"))
    pg.js_errors = []
    def on_pageerror(e):
        print(f"### PAGEERROR: {e}")
        pg.js_errors.append(str(e))
    pg.on("pageerror", on_pageerror)
    def on_console(message):
        if message.type in ("error", "warning"):
            print(f"### CONSOLE {message.type}: {message.text}")

    pg.on("console", on_console)
    yield pg
    context.close()


@pytest.fixture(autouse=True)
def _no_js_errors_per_test(request):
    if "web_app" not in request.fixturenames and "page" not in request.fixturenames:
        yield
        return
    page = request.getfixturevalue("page")
    start = len(page.js_errors)
    yield
    new = page.js_errors[start:]
    if new:
        raise AssertionError(f"JS errors during {request.node.name}: {new}")


@pytest.fixture(scope="session")
def web_app_url():
    return os.environ["WEB_APP_URL"]


@pytest.fixture(scope="session")
def web_app(page, web_app_url):
    from playwright.sync_api import expect
    from support.timeouts import ms
    page.set_default_timeout(ms())
    page.goto(web_app_url)
    expect(page.locator("text=custom port setting page")).to_be_visible(timeout=ms())
    port = int(os.environ["SERVER_PORT"])
    page.evaluate(f"window.dispatchEvent(new CustomEvent('set_port', {{ detail: {port} }}))")
    page.evaluate("window.dispatchEvent(new CustomEvent('navigate', { detail: '/' }))")
    return page


@pytest.fixture(autouse=True)
def _speed_multiplier(request):
    from support import speed
    speed.set_current(speed.multiplier_for(request.node.module.__name__))
    yield
    speed.set_current(1.0)


@pytest.fixture(scope="session")
def android(web_app):
    """The Android app, one per session, against the same server the web
    client uses."""
    from support.android.app import AndroidApp

    app = AndroidApp(int(os.environ["SERVER_PORT"]))
    yield app
    app.stop()


@pytest.fixture(scope="module")
def clean_world(web_app, android):
    """Module-scoped fixture clean_world that calls reset_world once."""
    from support import world
    world.reset_world(web_app, android)
    yield android


@pytest.fixture(autouse=True)
def _android_crash_check(request):
    if "android" not in request.fixturenames:
        yield
        return
    from support.android import logcat

    crashes_before = set(logcat.crash_lines())
    yield
    new_crashes = [line for line in logcat.crash_lines() if line not in crashes_before]
    if new_crashes:
        raise AssertionError(
            f"the app crashed during {request.node.name}: " + " ;; ".join(new_crashes[:3])
        )


@pytest.hookimpl(tryfirst=True)
def pytest_runtest_makereport(item, call):
    if call.excinfo is None:
        return
    try:
        from support.android import failure_summary

        if not failure_summary.is_a_failure(call.excinfo.value):
            return
        failure_summary.remember(item, call.excinfo)
    except Exception:
        pass


@pytest.hookimpl(trylast=True)
def pytest_runtest_logreport(report):
    """Save logcat for every Android test, pass or fail.

    Written when the test itself finishes (the `call` phase), so nothing the
    session teardown does ends up in it. A failure's logcat is written here too.
    """
    if report.when != "call":
        return
    # Saved for every test: fixture names do not appear in a nodeid, so there is
    # nothing here to filter on, and a web-only test's logcat is cheap.
    try:
        from support.android import artifacts

        artifacts.capture(report.nodeid.replace("/", "_").replace("::", "__"))
    except Exception:
        pass


def pytest_terminal_summary(terminalreporter):
    try:
        from support.android import failure_summary
        failure_summary.write_terminal_summary(terminalreporter)
    except Exception:
        pass