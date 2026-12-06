"""Helpers for the /imp_or_export page: open it, export, choose a zip from
the server's list, import it."""

import re

from playwright.sync_api import Page, expect

from support.timeouts import ms

EXPORT_BUTTON = "text=Export All Pages"
IMPORT_BUTTON = "text=Import Selected Zip"
ZIP_SELECT = "select"


def open_import_export(page: Page) -> None:
    page.evaluate(
        "window.dispatchEvent(new CustomEvent('navigate', { detail: '/imp_or_export' }))"
    )
    expect(page).to_have_url(re.compile(r"/imp_or_export$"), timeout=ms())
    expect(page.locator(EXPORT_BUTTON)).to_be_visible(timeout=ms())


def click_export(page: Page) -> None:
    page.locator(EXPORT_BUTTON).click()


def wait_for_zip_in_the_picker(page: Page, file_name: str) -> None:
    """Waits until the dropdown offers `file_name` as an option value.

    The page asks the server for the list when it mounts and again after an
    export, so the option appearing is the proof that the server saw the
    file and the page received it."""
    expect(page.locator(ZIP_SELECT)).to_be_visible(timeout=ms())
    expect(
        page.locator(f"{ZIP_SELECT} option", has_text=file_name)
    ).to_have_count(1, timeout=ms())


def choose_zip_by_name(page: Page, file_name: str) -> None:
    """Pick the option whose text is `file_name`. The option's value is the
    server's path, so choosing by name is also a check that the two travel
    together."""
    option = page.locator(f"{ZIP_SELECT} option", has_text=file_name)
    expect(option).to_have_count(1, timeout=ms())
    path = option.get_attribute("value")
    if not path:
        raise AssertionError(f"option {file_name!r} has no path value")
    page.select_option(ZIP_SELECT, value=path)


def click_import(page: Page) -> None:
    page.locator(IMPORT_BUTTON).click()
