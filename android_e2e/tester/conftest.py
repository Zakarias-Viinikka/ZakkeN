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
    # No --start-maximized: a maximized window ignores position, so the
    # layout step cannot put it on the right half.
    b = playwright_instance.chromium.launch(headless=headless)
    yield b
    b.close()


@pytest.fixture(scope="session", autouse=True)
def _lay_out_the_windows(web_app):
    """Emulator on the left (the orchestrator does that before pytest), web
    client on the right (done here, because the browser only exists now)."""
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
        # The page logs a wall of info lines that bury a failure. Errors and
        # warnings are the ones that mean something; the rest is noise.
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
    """The page, ready to run tests against. Lands on
    /custom_port_setting_page, sets the server port, navigates to /."""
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
    client uses. Built here rather than at module scope so the capability
    probe can cache the command set on the object."""
    from support.android.app import AndroidApp

    app = AndroidApp(int(os.environ["SERVER_PORT"]))
    yield app
    app.stop()


@pytest.fixture(autouse=True)
def _android_crash_check(request):
    """Fails a test that used the app if a crash marker appeared during it,
    and saves a screenshot + ui dump + logcat when the test itself failed.
    Does not stop the app: reset_world() owns that ordering, because a
    running client must be stopped before the server is wiped."""
    if "android" not in request.fixturenames:
        yield
        return
    from support.android import logcat

    crashes_before = set(logcat.crash_lines())
    yield
    # No `except` around the yield: pytest does not throw the test's failure
    # into a generator fixture, so a handler here would never run and the
    # screenshot it saved would never be written. The artifact half lives in
    # pytest_runtest_makereport, which does see the exception.
    new_crashes = [line for line in logcat.crash_lines() if line not in crashes_before]
    if new_crashes:
        raise AssertionError(
            f"the app crashed during {request.node.name}: " + " ;; ".join(new_crashes[:3])
        )


@pytest.hookimpl(tryfirst=True)
def pytest_runtest_makereport(item, call):
    """Build the report at the moment of failure: the device still holds the
    state that caused it, and the teardown after this would either change
    that state or replace the exception with its own. A test that never
    touched the app gets the reason alone, which is all there is."""
    if call.excinfo is None:
        return
    try:
        from support.android import failure_summary

        if not failure_summary.is_a_failure(call.excinfo.value):
            return
        failure_summary.remember(item, call.excinfo)
    except Exception:
        pass


def pytest_terminal_summary(terminalreporter):
    try:
        from support.android import failure_summary
        failure_summary.write_terminal_summary(terminalreporter)
    except Exception:
        pass
