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

# A tap is a coordinate and nothing else: the device answers it before the
# shell call returns. Sleeping afterwards delays every caller by a fixed
# amount to guess at a settle, and every caller here waits for a fact
# anyway (a title in the nav, a field on screen), which is the tap's real
# completion signal. So there is no settle.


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


def _bounds_area(node):
    """Width times height of the node's bounds, or 0 when they do not parse.
    A node can be in the dump with [[0,0][0,0]] and still be tappable by
    bounds, which would put the finger in the corner of the screen."""
    match = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", node.get("bounds") or "")
    if not match:
        return 0
    x1, y1, x2, y2 = (int(v) for v in match.groups())
    return max(0, x2 - x1) * max(0, y2 - y1)


def is_tappable(node):
    """Whether a human could press this node. uiautomator lists nodes the
    user cannot see or touch, and those are the ones whose coordinates send
    a tap somewhere else entirely."""
    if node.get("visible-to-user") == "false":
        return False
    if node.get("enabled") == "false":
        return False
    return _bounds_area(node) > 0


def tappable_nodes_with_text(root, text):
    return [n for n in nodes_with_text(root, text) if is_tappable(n)]


def nodes_with_content_desc(root, desc):
    return [n for n in root.iter("node") if n.get("content-desc") == desc]


def tap(node, what=""):
    """Press the middle of the node. Prints where the finger went, because a
    tap that lands somewhere else is invisible otherwise: the dump it was
    computed from can be a second and a half old, and the screen it lands on
    is not the screen it was read from."""
    bounds = node.get("bounds") or ""
    match = re.match(r"\[(-?\d+),(-?\d+)\]\[(-?\d+),(-?\d+)\]", bounds)
    if not match:
        raise UiDumpError(f"node has no usable bounds: {bounds!r}")
    x1, y1, x2, y2 = (int(v) for v in match.groups())
    cx, cy = (x1 + x2) // 2, (y1 + y2) // 2
    print(f'### TAP {what!r} at {cx},{cy} bounds={bounds}')
    adb.shell(f"input tap {cx} {cy}")


def tap_text(text):
    """Tap the one visible node carrying this text. More than one visible
    match is an error rather than a coin toss: taking the first in document
    order is how a tap ends up on a row behind the thing it was aimed at."""
    root = dump()
    candidates = tappable_nodes_with_text(root, text)
    if not candidates:
        from support.android import failure_summary
        raise AssertionError(
            f"no visible ui node with text {text!r}. "
            f"On screen: {failure_summary.screen_line()}"
        )
    if len(candidates) > 1:
        from support.android import failure_summary
        raise AssertionError(
            f"{len(candidates)} visible ui nodes carry the text {text!r}, so which one "
            f"to press is a guess. On screen: {failure_summary.screen_line()}"
        )
    tap(candidates[0], what=text)


def text_present(text):
    return bool(tappable_nodes_with_text(dump(), text))


def wait_text(text, timeout_secs=None):
    """Polls until the text is on screen or the budget is spent. A dump
    already running is allowed to finish: one that has not answered yet has
    not said the text is missing, and checking the clock in front of it
    reports a nav that is there as one that never came.

    No sleep between polls. One dump costs 1.1-1.9 s on its own, so it is
    already the pause; adding to it only lengthens a failed wait."""
    if timeout_secs is None:
        timeout_secs = _default_secs()
    deadline = time.time() + timeout_secs
    while True:
        if text_present(text):
            return True
        if time.time() >= deadline:
            return False


def tap_content_desc(desc):
    root = dump()
    candidates = [n for n in nodes_with_content_desc(root, desc) if is_tappable(n)]
    if not candidates:
        from support.android import failure_summary
        raise AssertionError(
            f"no visible ui node with content-desc {desc!r}. "
            f"On screen: {failure_summary.screen_line()}"
        )
    if len(candidates) > 1:
        from support.android import failure_summary
        raise AssertionError(
            f"{len(candidates)} visible ui nodes carry the content-desc {desc!r}, so "
            f"which one to press is a guess. On screen: {failure_summary.screen_line()}"
        )
    tap(candidates[0], what=desc)


def dismiss_system_dialogs():
    """Taps Allow / Wait / OK if a permission or ANR dialog is on screen.
    Compose popups are not system dialogs and are left alone."""
    try:
        root = dump()
    except UiDumpError:
        return
    for label in ("Allow", "While using the app", "Wait", "OK", "Close app"):
        candidates = tappable_nodes_with_text(root, label)
        if candidates:
            tap(candidates[0])
            return


def login_text_field():
    root = dump()
    return [
        n
        for n in root.iter("node")
        if n.get("class") == "android.widget.EditText" and is_tappable(n)
    ]


NEW_PAGE_BUTTON = "+ New Page"
CREATE_BUTTON = "Create"


def create_page(name):
    """Tap + New Page, type the name, tap Create. Names the tests use are
    [A-Za-z0-9 ] only, so `input text` escapes as spaces -> %s and nothing
    else."""
    dismiss_system_dialogs()
    tap_text(NEW_PAGE_BUTTON)
    field = _wait_for_field(name)
    if field is None:
        from support.android import failure_summary
        raise AssertionError(
            "the New Page dialog never showed a text field. "
            f"On screen: {failure_summary.screen_line()}"
        )
    tap(field)
    adb.shell('input text "' + name.replace(" ", "%s") + '"')
    tap_text(CREATE_BUTTON)
    if not wait_text(name):
        from support.android import failure_summary
        raise AssertionError(
            f"page {name!r} never appeared in the nav after Create. "
            f"On screen: {failure_summary.screen_line()}"
        )


def _wait_for_field(name_for_the_message):
    """The dialog renders after the tap that opened it, so this polls until
    the field is there or the default budget is spent. It returns on the
    first dump that sees one, so a dialog that opens quickly costs one dump,
    and one that opens slowly is not mistaken for one that never opened."""
    deadline = time.time() + _default_secs()
    while True:
        try:
            fields = login_text_field()
        except UiDumpError:
            fields = []
        if fields:
            return fields[0]
        if time.time() >= deadline:
            _print_why_no_field(name_for_the_message)
            return None


def _print_why_no_field(name_for_the_message):
    """What the last dump actually held. A dialog that opened and a tap that
    landed elsewhere look identical from the assertion, and the difference is
    in which nodes were on screen and whether anything looked like input."""
    try:
        root = dump()
    except UiDumpError as e:
        print(f"### NO FIELD for {name_for_the_message!r}: no dump either: {e}")
        return
    rows = []
    for node in root.iter("node"):
        text = node.get("text") or node.get("content-desc")
        if text:
            rows.append(
                f"{text!r} class={node.get('class')} "
                f"tappable={is_tappable(node)} bounds={node.get('bounds')}"
            )
    print(f"### NO FIELD for {name_for_the_message!r}: {len(rows)} node(s) with text")
    for row in rows[:30]:
        print(f"### NO FIELD {row}")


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
