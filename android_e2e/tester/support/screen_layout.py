"""Window placement with Playwright's CDP, the way
complete_e2e/tester/support/two_browser_stage.py does it.

The emulator is placed by the orchestrator with wmctrl. Chromium is not a
normal window under the window manager until it is up, so wmctrl sees it
late or not at all; CDP works directly on the browser's own window.

Best-effort: if the screen size cannot be read or CDP refuses, the run
carries on, because no assertion depends on anything being visible."""

import tkinter as tk


def put_the_browser_on_the_right(page):
    """Move the window holding `page` to the right half of the screen."""
    try:
        screen_w, screen_h = _get_screen_size()
    except Exception as e:
        print(f"### no screen size, leaving the browser where it is: {e}")
        return
    try:
        browser = page.context.browser
        cdp = browser.new_browser_cdp_session()
        targets = cdp.send("Target.getTargets")
        pages = [t for t in targets["targetInfos"] if t["type"] == "page"]
        if not pages:
            print("### no page target, leaving the browser where it is")
            return
        result = cdp.send("Browser.getWindowForTarget", {"targetId": pages[0]["targetId"]})
        window_id = result["windowId"]
        half = screen_w // 2
        # Chromium's setWindowBounds treats left/top as the OUTER frame, so a
        # plain left=half lands the frame at the midline while the window
        # manager may re-centre it if the width is not set at the same time.
        # Set state, then size, then position, which is the order CDP needs.
        cdp.send(
            "Browser.setWindowBounds",
            {"windowId": window_id, "bounds": {"windowState": "normal"}},
        )
        cdp.send(
            "Browser.setWindowBounds",
            {
                "windowId": window_id,
                "bounds": {"width": half, "height": screen_h},
            },
        )
        cdp.send(
            "Browser.setWindowBounds",
            {
                "windowId": window_id,
                "bounds": {"left": half, "top": 0},
            },
        )
        landed = cdp.send("Browser.getWindowBounds", {"windowId": window_id})
        print(f"### screen {screen_w}x{screen_h}, wanted browser at left={half}, "
              f"browser is now at {landed['bounds']}")
    except Exception as e:
        print(f"### could not move the browser window: {e}")


def _get_screen_size():
    root = tk.Tk()
    root.withdraw()
    width = root.winfo_screenwidth()
    height = root.winfo_screenheight()
    root.destroy()
    return width, height