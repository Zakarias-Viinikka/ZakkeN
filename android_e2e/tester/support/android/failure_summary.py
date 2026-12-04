"""What a failing test leaves behind, readable from that run alone.

Every line starts with a fixed marker, so the reason is one grep away and
the whole report is another:

    ### FAIL test ...     the test, the exception, the line in the tester
    ### WEB ...           the web client: url, js errors, popups it showed
    ### SCREEN ...        what was on the device
    ### APP ...           the app's own log, by tag, oldest last
    ### POPUP ...         popups the app showed
    ### CRASH ...         crash markers

Collected while the device still holds the failing state, printed at the end
of the run by `pytest_terminal_summary`, not during teardown: a test logs
hundreds of lines, and the reason has to come after them, not inside them.

Best-effort throughout. A summary that throws would replace the real failure
with a worse one.
"""

import os
import re

import pytest

from support.android import logcat

# Tags that carry the app's own account of what happened, in the order the
# report prints them so two runs of the same failure read the same way.
INTERESTING_TAGS = (
    "E2EChanges",
    "PageInputQueue",
    "PageInputExecutor",
    "CmBridge",
    "SyncApply",
    "GlobalPopup",
    "ViewPage",
    "EditableBlock",
)

# One fast-typing run logs a line per keystroke, so a whole test logs
# hundreds. The tail says what happened last, which is what a failure is
# about; the rest is the same line with a different letter.
LINES_PER_TAG = 12

# How many strings off the screen one failure message shows before it stops.
SCREEN_TEXTS_IN_A_MESSAGE = 20

# `12-01 10:23:45.678  1234  5678 I E2EChanges: message`, the format
# logcat.dump() asks for. The tag is the one field with no spaces.
_THREADTIME = re.compile(
    r"^\d\d-\d\d\s+\d\d:\d\d:\d\d\.\d+\s+\d+\s+\d+\s+[VDIWEF]\s+(\S+)\s*:"
)

# Test name -> the report lines for it. Filled during the run, drained at
# the end of it.
_reports = {}


# ---- what pytest calls -----------------------------------------------


def is_a_failure(exception):
    """A skip and an xfail are decisions, not failures: nothing to save and
    nothing to report. Both arrive as exceptions, so every handler that
    treats an exception as a failure asks this first."""
    return not isinstance(exception, (pytest.skip.Exception, pytest.xfail.Exception))


def remember(item, excinfo):
    """Build the report now, while the device still holds the state that
    caused the failure. Called from `pytest_runtest_makereport`, which is
    the moment of the failure and still ahead of every teardown.

    A test that fails and then fails again in teardown keeps its first
    report: the call-phase failure is the one being diagnosed, and a
    teardown that broke afterwards would bury it."""
    if item.name in _reports:
        return
    try:
        lines = [f"### FAIL test {item.name}"]
        lines += _reason_lines(excinfo.value, excinfo.tb)
        lines += _web_lines(item)
        if "android" in item.fixturenames:
            lines += _android_lines()
        _reports[item.name] = lines
    except Exception as e:
        _reports[item.name] = [f"### FAIL summary could not be built: {e}"]


def write_terminal_summary(terminalreporter):
    if not _reports:
        return
    write = terminalreporter.write_line
    write("")
    write("=" * 30 + " what failed " + "=" * 30)
    for lines in _reports.values():
        for line in lines:
            write(line)
    _reports.clear()


# ---- usable from an assertion too ------------------------------------


def screen_texts():
    """What a person can read on the device right now, deduped, or a single
    line saying why it could not be read. Safe to call in a message."""
    from support.android import ui

    try:
        texts = ui.current_texts()
    except Exception as e:
        return [f"(no ui dump: {e})"]
    seen = dict.fromkeys(t.strip() for t in texts)
    return [t for t in seen if t]


def screen_line():
    """The screen as one short line, for appending to an assertion."""
    texts = screen_texts()
    if not texts:
        return "nothing with text is on screen"
    shown = texts[:SCREEN_TEXTS_IN_A_MESSAGE]
    hidden = len(texts) - len(shown)
    line = " | ".join(shown)
    if hidden > 0:
        line += f" | (+{hidden} more)"
    return line


# ---- the parts -------------------------------------------------------


def _android_lines():
    lines = [f"### SCREEN {screen_line()}"]
    text, error = _read_logcat()
    if error:
        lines.append(f"### FAIL logcat (could not read the app's log: {error})")
        return lines
    return lines + _app_log_lines(text) + _popup_lines(text) + _crash_lines(text)


def _web_lines(item):
    """The web client's half: where it was, what threw, and the popups the
    app showed. `app_said` already drops our own narration, which is most of
    what a passing run puts on the page."""
    page = item.funcargs.get("page")
    if page is None:
        return []
    from support import narrate

    lines = []
    try:
        lines.append(f"### WEB url {page.url}")
    except Exception:
        pass
    for error in getattr(page, "js_errors", [])[-LINES_PER_TAG:]:
        lines.append(f"### WEB js error {error}")
    # app_said() returns a sentence that already starts with "The app
    # showed:", so the marker goes straight in front of it.
    said = narrate.app_said(page)
    if said:
        lines.append(f"### WEB{said}")
    return lines


def _reason_lines(exception, traceback):
    """The exception's own words in one line, then the frame in the tester
    that raised it. A message that spans lines is cut to its first, because
    the second is usually an f-string's context, which the APP lines below
    say better."""
    message = (str(exception).strip().splitlines() or ["(no message)"])[0]
    lines = [f"### FAIL reason {type(exception).__name__}: {message}"]
    where = _deepest_tester_frame(traceback)
    if where:
        lines.append(f"### FAIL at {where}")
    return lines


def _deepest_tester_frame(traceback):
    """The last frame inside the tester. A frame in `tests/` beats one in
    `support/`, because that is the line the test itself wrote."""
    root = _tester_root()
    in_support = None
    in_test = None
    while traceback is not None:
        path = os.path.abspath(traceback.tb_frame.f_code.co_filename)
        if path.startswith(root):
            relative = os.path.relpath(path, root)
            here = f"{relative}:{traceback.tb_lineno}"
            in_support = here
            if not relative.startswith("support" + os.sep):
                in_test = here
        traceback = traceback.tb_next
    return in_test or in_support


def _tester_root():
    return os.path.dirname(os.path.dirname(os.path.dirname(os.path.abspath(__file__))))


def _read_logcat():
    """One read for the whole report, as (text, error_message). Three
    separate reads cost three adb round trips and can disagree with each
    other. The error is returned rather than logged because the report has
    nowhere to log to and must not throw."""
    try:
        return logcat.dump(), None
    except Exception as e:
        return None, str(e)


def _app_log_lines(text):
    by_tag = {}
    for line in text.splitlines():
        match = _THREADTIME.match(line)
        if match:
            by_tag.setdefault(match.group(1), []).append(line.strip())
    lines = []
    for tag in INTERESTING_TAGS:
        got = by_tag.get(tag) or []
        if not got:
            continue
        if len(got) > LINES_PER_TAG:
            lines.append(f"### APP {tag}: {len(got) - LINES_PER_TAG} earlier lines dropped")
        lines += [f"### APP {line}" for line in got[-LINES_PER_TAG:]]
    if not lines:
        lines.append("### APP none (nothing under any tag the report reads)")
    return lines


def _popup_lines(text):
    return [
        f"### POPUP {kind} {message}" for kind, message in logcat.popups_from(text)
    ]


def _crash_lines(text):
    return [
        f"### CRASH {line.strip()}"
        for line in text.splitlines()
        if any(marker in line for marker in logcat.CRASH_MARKERS)
    ]