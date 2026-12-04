import tkinter as tk

from playwright.sync_api import sync_playwright


class TwoBrowserStage:
    """Two Chromium windows side by side, with a method per layout.

    The caller uses `.brave` and `.edge` as ordinary Playwright Pages.
    Everything about positioning and window ids stays inside this file.

    The two *browsers* are launched once and live as long as the stage does
    (`launch`). The two *contexts* are thrown away and rebuilt per test
    (`new_fresh_contexts`), because a context carries all the browser storage:
    a fresh one is already a fresh install, so a test does not have to wipe the
    client through the app's own reset button and wait for that reload.
    """

    def __init__(self, brave_browser, brave_cdp, brave_window_id,
                 edge_browser, edge_cdp, edge_window_id, screen_w, screen_h):
        self._brave_browser = brave_browser
        self._brave_cdp = brave_cdp
        self._brave_window_id = brave_window_id
        self._edge_browser = edge_browser
        self._edge_cdp = edge_cdp
        self._edge_window_id = edge_window_id
        self._screen_w = screen_w
        self._screen_h = screen_h
        self._brave_context = None
        self._edge_context = None
        self.fresh_contexts = False
        self.brave = None
        self.edge = None

    @classmethod
    def launch(cls, playwright):
        """Launch the two browsers and position their windows. No page yet."""
        screen_w, screen_h = _get_screen_size()

        import os
        headless = os.environ.get("HEADLESS") == "1"
        brave_browser = playwright.chromium.launch(headless=headless)
        edge_browser = playwright.chromium.launch(headless=headless)

        # Each browser needs one live page for `Browser.getWindowForTarget` to
        # name a window. It is a real context that stays up for the life of the
        # browser: closing it would close the browser's only window, and then
        # setWindowBounds has nothing to position. `new_fresh_contexts` replaces
        # it before the test looks at anything.
        brave_browser.new_context().new_page()
        edge_browser.new_context().new_page()

        brave_cdp, brave_window_id = _get_window(brave_browser)
        edge_cdp, edge_window_id = _get_window(edge_browser)

        stage = cls(
            brave_browser, brave_cdp, brave_window_id,
            edge_browser, edge_cdp, edge_window_id,
            screen_w, screen_h,
        )
        stage.share_screen_with_edge_and_brave()
        return stage

    def new_fresh_contexts(self, url, console_prefixes=("BRAVE", "EDGE")):
        """Throw away both contexts and make new ones, then open `url` in each.
        A new context has empty local storage, so both clients come up as a
        fresh install with nothing registered. The browsers keep their one
        placeholder window from `launch`, so they never lose their window id."""
        from support.timeouts import ms

        self.close_contexts()

        brave_context = self._brave_browser.new_context(no_viewport=True)
        brave_context.add_init_script("window.__popups_unclickable__ = true;")
        brave_page = brave_context.new_page()
        brave_page.set_default_timeout(ms())
        brave_page.on(
            "console",
            lambda m, p=console_prefixes[0]: print(f"### {p} CONSOLE {m.type}: {m.text}"),
        )
        brave_page.goto(url)
        _add_label(brave_page, "BRAVE", "#1a3fd4")

        edge_context = self._edge_browser.new_context(no_viewport=True)
        edge_context.add_init_script("window.__popups_unclickable__ = true;")
        edge_page = edge_context.new_page()
        edge_page.set_default_timeout(ms())
        edge_page.on(
            "console",
            lambda m, p=console_prefixes[1]: print(f"### {p} CONSOLE {m.type}: {m.text}"),
        )
        edge_page.goto(url)
        _add_label(edge_page, "EDGE", "#c81a1a")

        self._brave_context = brave_context
        self._edge_context = edge_context
        self.brave = brave_page
        self.edge = edge_page
        self.fresh_contexts = True

    def close_contexts(self):
        """Close the two contexts this test opened. The placeholder contexts
        from `launch` are never touched: they are what keeps each browser's
        window alive and positionable. Safe to call twice."""
        for context in (self._brave_context, self._edge_context):
            if context is not None:
                try:
                    context.close()
                except Exception:
                    pass
        self._brave_context = None
        self._edge_context = None
        self.brave = None
        self.edge = None

    def close(self):
        """Close this test's contexts, leaving the browsers up for the next
        test. Called at the end of a test body."""
        self.close_contexts()
        self.fresh_contexts = False

    def close_browsers(self):
        """Close both browsers. The module-scoped fixture owns this."""
        self.close_contexts()
        self._brave_browser.close()
        self._edge_browser.close()

    def make_brave_big(self):
        _show_at(self._brave_cdp, self._brave_window_id, 0, 0, self._screen_w, self._screen_h)
        _minimize(self._edge_cdp, self._edge_window_id)

    def make_edge_big(self):
        _minimize(self._brave_cdp, self._brave_window_id)
        _show_at(self._edge_cdp, self._edge_window_id, 0, 0, self._screen_w, self._screen_h)

    def share_screen_with_edge_and_brave(self):
        half = self._screen_w // 2
        _show_at(self._brave_cdp, self._brave_window_id, 0, 0, half, self._screen_h)
        _show_at(self._edge_cdp, self._edge_window_id, half, 0, half, self._screen_h)


def _get_screen_size():
    root = tk.Tk()
    root.withdraw()
    width = root.winfo_screenwidth()
    height = root.winfo_screenheight()
    root.destroy()
    return width, height


def _get_window(browser):
    cdp = browser.new_browser_cdp_session()
    targets = cdp.send("Target.getTargets")
    pages = [t for t in targets["targetInfos"] if t["type"] == "page"]
    if not pages:
        raise RuntimeError("browser has no page target yet")
    result = cdp.send("Browser.getWindowForTarget", {"targetId": pages[0]["targetId"]})
    return cdp, result["windowId"]


def _show_at(cdp, window_id, x, y, w, h):
    cdp.send(
        "Browser.setWindowBounds",
        {"windowId": window_id, "bounds": {"windowState": "normal"}},
    )
    cdp.send(
        "Browser.setWindowBounds",
        {"windowId": window_id, "bounds": {"left": x, "top": y, "width": w, "height": h}},
    )


def _minimize(cdp, window_id):
    cdp.send(
        "Browser.setWindowBounds",
        {"windowId": window_id, "bounds": {"windowState": "minimized"}},
    )


def _add_label(page, text, color):
    page.evaluate(
        f"""
        () => {{
            const d = document.createElement('div');
            d.id = '__spike_label__';
            d.textContent = '{text}';
            d.style.cssText = 'position:fixed;top:0;right:0;padding:12px 24px;background:{color};color:white;font-size:28px;font-weight:bold;z-index:2147483647;font-family:sans-serif;pointer-events:none;';
            document.body.appendChild(d);
        }}
        """
    )