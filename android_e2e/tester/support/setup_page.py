import random
import re

from playwright.sync_api import Page, expect


def on_setup_page(page: Page) -> bool:
    return page.url.rstrip("/").endswith("/setup")


def setup_page_register(page: Page, name: str) -> None:
    from support.timeouts import ms
    field = page.locator('[data-testid="username_input"]')
    for attempt in (1, 2):
        # The app can still be reloading into /setup when we get here, and a
        # reload wipes whatever was typed. Wait for the load to finish and
        # re-check the value right before the click.
        page.wait_for_load_state("load", timeout=ms())
        expect(field).to_be_visible(timeout=ms())
        field.fill(name)
        page.evaluate("document.fonts.ready")
        expect(field).to_have_value(name, timeout=ms())
        page.click('[data-testid="finish_setup_button"]')
        try:
            expect(page).to_have_url(re.compile(r"/Menu$"), timeout=ms())
            return
        except AssertionError:
            if attempt == 2:
                raise


def bring_up_registered(page: Page, port: int, name_prefix: str) -> None:
    """Land the page at /Menu. Handles all three entry states:
       - on /custom_port_setting_page (fresh tab): set port, navigate to /,
         then register.
       - on /setup (e.g. after reset_everything wiped user_id): register.
       - on /Menu (already registered): do nothing.
    """
    # Wait for any in-flight reload to settle first, otherwise page.url can
    # still be the pre-reset URL and we'd wrongly conclude "already on /Menu".
    if "custom_port_setting_page" not in page.url:
        from support.timeouts import ms
        page.wait_for_url(re.compile(r"/(setup|Menu|custom_port_setting_page)$"), timeout=ms())

    if "custom_port_setting_page" in page.url:
        from support.timeouts import ms
        expect(page.locator("text=custom port setting page")).to_be_visible(timeout=ms())
        page.evaluate(f"window.dispatchEvent(new CustomEvent('set_port', {{ detail: {port} }}))")
        page.evaluate("window.dispatchEvent(new CustomEvent('navigate', { detail: '/' }))")
        page.wait_for_url(re.compile(r"/(setup|Menu)$"), timeout=ms())

    if on_setup_page(page):
        name = f"{name_prefix}_{random.randint(100000, 999999)}"
        setup_page_register(page, name)
    else:
        expect(page).to_have_url(re.compile(r"/Menu$"))
