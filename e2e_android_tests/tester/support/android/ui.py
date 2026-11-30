"""ui automator-based lookups and taps. The Compose nav rows are plain
text, so a title is findable by exact text. Block text lives in CM6
WebViews and is NOT in these dumps: never assert block text this way."""

import re
import time
import xml.etree.ElementTree as ET

from support.android import adb

from support.timeouts import secs as _default_secs

# One uiautomator dump. The device process is given up to 2 s by the app
# itself, then serialises; measured 1.1-1.9 s. 2 s cut it off, so this one
# call site gets a documented 5 s hang guard. Not a wait: a dump that
# takes 5 s failed.
DUMP_TIMEOUT_SECS = 5.0

# One tap and its state settle. Not measured.
TAP_SETTLE_SECS = 0.5


class UiDumpError(RuntimeError):
    pass


def _parse(xml_text):
    # uiautomator prints a "UI hierchary dumped to: ..." line before the
    # hierarchy and another after it, on the same stream. Cut to the root
    # element so ElementTree sees only XML.
    start = xml_text.find("<")
    if start < 0:
        raise UiDumpError(f"uiautomator returned no XML: {xml_text[:200]!r}")
    end = xml_text.rfind("</hierarchy>")
    if end >= 0:
        xml_text = xml_text[start : end + len("</hierarchy>")]
    else:
        xml_text = xml_text[start:]
    return ET.fromstring(xml_text)


def dump():
    """The current hierarchy as an ElementTree root. Retries the known
    idle-state failure a couple of times."""
    last_error = None
    for _ in range(3):
        try:
            raw = adb.exec_out("uiautomator dump /dev/tty", timeout=DUMP_TIMEOUT_SECS)
        except Exception as e:
            last_error = e
            time.sleep(0.3)
            continue
        text = raw.decode(errors="replace")
        if "could not get idle state" in text:
            last_error = UiDumpError("uiautomator: could not get idle state")
            time.sleep(0.3)
            continue
        try:
            return _parse(text)
        except Exception as e:
            last_error = e
            time.sleep(0.3)
    raise UiDumpError(f"could not read a ui dump: {last_error}")


def nodes_with_text(root, text):
    found = []
    for node in root.iter("node"):
        if node.get("text") == text or node.get("content-desc") == text:
            found.append(node)
    return found


def nodes_with_content_desc(root, desc):
    return [n for n in root.iter("node") if n.get("content-desc") == desc]


def tap(node):
    bounds = node.get("bounds") or ""
    match = re.match(r"\[(\d+),(\d+)\]\[(\d+),(\d+)\]", bounds)
    if not match:
        raise UiDumpError(f"node has no usable bounds: {bounds!r}")
    x1, y1, x2, y2 = (int(v) for v in match.groups())
    cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
    adb.shell(f"input tap {cx} {cy}")
    time.sleep(TAP_SETTLE_SECS)


def tap_text(text):
    root = dump()
    candidates = nodes_with_text(root, text)
    if not candidates:
        raise AssertionError(f"could not find a ui node with text {text!r}")
    tap(candidates[0])


def text_present(text):
    return bool(nodes_with_text(dump(), text))


def wait_text(text, timeout_secs=None):
    if timeout_secs is None:
        timeout_secs = _default_secs()
    deadline = time.time() + timeout_secs
    while time.time() < deadline:
        if text_present(text):
            return True
        time.sleep(0.5)
    return False


def tap_content_desc(desc):
    root = dump()
    candidates = nodes_with_content_desc(root, desc)
    if not candidates:
        raise AssertionError(f"could not find a ui node with content-desc {desc!r}")
    tap(candidates[0])


def dismiss_system_dialogs():
    """Taps Allow / Wait / OK if a permission or ANR dialog is on screen.
    Compose popups are not system dialogs and are left alone."""
    try:
        root = dump()
    except UiDumpError:
        return
    for label in ("Allow", "While using the app", "Wait", "OK", "Close app"):
        candidates = nodes_with_text(root, label)
        if candidates:
            tap(candidates[0])
            return


def login_text_field():
    root = dump()
    candidates = [n for n in root.iter("node") if n.get("class") == "android.widget.EditText"]
    return candidates


NEW_PAGE_BUTTON = "+ New Page"
CREATE_BUTTON = "Create"

def create_page(name):
    """Tap + New Page, type the name, tap Create. Names the tests use are
    [A-Za-z0-9 ] only, so `input text` escapes as spaces -> %s and nothing
    else."""
    dismiss_system_dialogs()
    tap_text(NEW_PAGE_BUTTON)
    field = _wait_for_field()
    if field is None:
        raise AssertionError("the New Page dialog never showed a text field")
    tap(field)
    adb.shell('input text "' + name.replace(" ", "%s") + '"')
    tap_text(CREATE_BUTTON)
    if not wait_text(name):
        raise AssertionError(f"page {name!r} never appeared in the nav after Create")


def _wait_for_field():
    import time as _time
    from support.timeouts import secs as _secs
    deadline = _time.time() + _secs()
    while _time.time() < deadline:
        try:
            fields = login_text_field()
        except UiDumpError:
            fields = []
        if fields:
            return fields[0]
        _time.sleep(0.1)
    return None


def current_texts():
    """Every non-empty text and content-desc on screen. Used in failure
    messages so a missing title says what is actually there."""
    try:
        root = dump()
    except UiDumpError as e:
        return [f"(no ui dump: {e})"]
    out = []
    for node in root.iter("node"):
        for attr in ("text", "content-desc"):
            value = node.get(attr)
            if value:
                out.append(value)
    return out
