# The e2e action system

Written 2026-12-01. Describes the debug command bus's second half: one
broadcast that carries a whole script of editor actions, run in-app with
in-app pacing. Reference for the one-shot commands themselves is the
"E2E command bus" section of `AI_READ_THIS.md`.

## Why it exists

`adb shell am broadcast` costs 100-200 ms per call. Anything that needs
two edits inside one 500 ms batcher window, or needs to know exactly how
far apart two keystrokes were, cannot be driven from the tester over adb.
So the tester sends a list and the app executes it back to back.

## Pieces

- `app/src/debug/java/z/zndroid/E2eActionRunner.kt` - the runner. All the
  commands below except the trivial ones live here.
- `app/src/debug/java/z/zndroid/E2eReceiver.kt` - the receiver. Adds
  `run_steps`, `await_page_ready`, `await_block_text`, `editor_state` at
  `CONTRACT = 2`, and holds `LONG_COMMANDS`.
- `app/src/debug/java/z/zndroid/editor/E2eEditorRegistry.kt` (real) and
  `app/src/release/java/z/zndroid/editor/E2eEditorRegistry.kt` (stub) -
  block id to WebView, plus the event counters.
- `app/src/debug/java/z/zndroid/E2eSpecialMenuBridge.kt` (real) and
  `app/src/release/java/z/zndroid/E2eSpecialMenuBridge.kt` (stub) - the
  special menu's button boxes, recorded by its buttons while they are
  composed, and the window root the menu is on. Read by
  `press_menu_button`.
- `app/src/main/java/z/zndroid/markdown_conversion/cm.kt` - the
  `userType` / `userKey` / `userClear` / `hasFocus` wrappers.
- `cqrs_state_synchronization/web_interface/markdown_js/src/editor.js` -
  the JS side. `update.sh` copies the built bundle into
  `assets/markdown_web_output/cm_bridge.js`.
- `android_e2e/tester/support/android/app.py` - the Python client:
  `run_steps`, `await_page_ready`, `await_block_text`, `editor_state`,
  and the step builders `type_step`, `key_step`, `caret_step`,
  `clear_step`, `delete_block_step`, `move_up_step`, `move_down_step`,
  `pause_step`. Also the marker commands, the tap and menu-press commands
  below.

## Markers

Six one-shot commands, added 2026-12-06 with the marker port. They exist
because the marker menu is Compose UI the tester cannot reach: no uiautomator
helper survives in the live suite, and the double-tap that opens the menu is
at the edge of `doubleTapTimeoutMillis` over adb. So the commands call the
same functions the buttons call.

- `place_marker {page_id, block_id, which}` — `which` is 1 or 2. Reads the
  caret out of that block with `Cm.getSelection` and writes it into
  `PageSession.marker1` / `marker2`, exactly like `ViewPage.placeMarker`.
- `clear_markers {page_id}`
- `marker_action {page_id, op}` — `op` is `copy`, `cut` or `delete`.
- `marker_state {page_id}` — `{marker1, marker2, has_selection, segments}`.
  `segments` is the derived span block by block, in document order.
- `marker_decorations {block_id}` — how many badge-1, badge-2 and highlight
  elements the block's editor actually drew. Uses
  `cmBridge.markerDecorationCounts`, a read-only hook added to
  `markdown_js/src/editor.js` for this: web's tests count
  `.cm-marker-badge-1` straight out of the page, and a test with no DOM needs
  the same answer some other way.
- `clipboard_text` — the clipboard's current text, which is how a copy test
  proves the text arrived without a clipboard permission model.

`test_004_markers.py` is the reader.

## Wikilink labels

One command, added 2026-12-19 with `test_020_wikilink_title.py`:

- `wikilink_labels {block_id}` - the text drawn in each `.cm-wikilink`
  span of the block's editor, in DOM order, answered as `{labels: [...]}`.
  Uses `cmBridge.wikilinkLabels`, a read-only hook in
  `markdown_js/src/editor.js` added for this, the same idea as
  `markerDecorationCounts`: a `[[PageNav|id]]` link is supposed to draw
  the target page's title, and a test with no DOM needs the label some
  other way.

`test_020_wikilink_title.py` is the reader: create a page, type
`[[PageNav|<id>]]` into a body block, assert the drawn label is the title
and not `PageNav`.

## Taps and menu presses

Three commands, added with `test_019_double_tap_marker.py`. The live suite may
not use `adb shell input tap`, so the taps are dispatched into the window from
inside the app as real down/up touch events, the way a finger's are. They are
the few commands that reach the WebView through the window instead of through
`Cm`: CodeMirror's caret placement is native, and that is what a double tap is
about.

- `tap {block_id, fraction}` — one tap at `fraction` along the block's text
  (0 is the start, 1 the end), vertically on the line, measured from the
  text's own box in the DOM so it lands in the text. `fraction` defaults to
  0.6, `hold_ms` to 30 (clamped to 1..500). Answers `x`, `y` and `selection`,
  the selection read right after the tap.
- `double_tap {block_id, gap_ms=80, fraction, hold_ms}` — the same, twice,
  `hold_ms` down time per tap, `gap_ms` between them. Waits 400 ms after the
  taps (300 ms for a single tap) so the native caret placement, the guard's
  150 ms restore and the Compose menu open all land.
- `press_menu_button {label, after_ms=0}` — a real touch at the centre of a
  special-menu Compose button's on-screen box, so the button's own `onClick`
  runs. Waits for the box to exist (up to `timeout_ms`, 2 s by default),
  waits `after_ms` the way a user reads the menu before pressing, then waits
  until two reads 60 ms apart agree before pressing, because the keyboard and
  the menu's own layout can move the button while it appears. Answers `label`,
  `x` and `y`.

The boxes come from `E2eSpecialMenuBridge`: `special_menu/MarkerCmp.kt`'s
`MenuButton` records its `boundsInWindow` on every placement and forgets it on
dispose, and `special_menu/core.kt`'s `SpecialMenu` attaches the window root
and detaches it when it leaves composition. Release builds get the no-op stub.
So "Marker 1", "Marker 2" and "Clear" are pressed for real. The gap is timed
with a spin on `SystemClock.uptimeMillis()`, not `delay`: a `delay` on Main
overshoots by a frame and put a 260 ms gap at 310 ms, outside
`doubleTapTimeoutMillis`.

`test_019_double_tap_marker.py` is the reader: tap, double tap elsewhere, press
the real Marker 1, and check the marker landed where the caret was before the
double tap.

`run_steps`, `await_page_ready`, `await_block_text`, `editor_state`,
`focus_block`, `tap`, `double_tap` and `press_menu_button` are in
`E2eReceiver.LONG_COMMANDS`: the receiver calls
`pending.finish()` immediately and lets the coroutine write the reply
file. Holding a `goAsync` broadcast open for seconds risks the broadcast
watchdog. The tester polls for the file either way.

## The JS hooks

`cmBridge.userType(id, text)` and `cmBridge.userKey(id, key)` dispatch real
`KeyboardEvent`s on the editor's content DOM, one per code point (via
`Array.from`, so surrogate pairs are not split), with a `code` synthesised
from the key: `KeyX` / `DigitN` for letters and digits, `Space`, the name
for Enter / Backspace / Delete / Tab / Escape / Home / End / Arrows, and
`"Punctuation"` for any other single character. That last case matters:
`input_capture.js` leaves a keydown with an empty `code` to the IME
(typedTextFor returns null), so before 2026-12-19 a hook-typed `[`, `|`
or `]` was dropped and a typed `[[PageNav|id]]` never became a link. Dispatching rather than calling into CodeMirror is deliberate:
the window's capture-phase listener in `input_capture.js` sees them, so the
input goes through the page input queue exactly as a finger's does, and the
executor decides and replays the key against a snapshot taken at apply time.
`userClear(id)` replaces the document through a normal user transaction.
`hasFocus(id)` is `view.hasFocus`. It was added 2026-12-06: `cm.rs` had always
declared it and nothing had ever defined it, so every call answered `false` (or
threw, on web).

A code point typed this way reaches the database through the same path as a
person's keystroke. That is the point: a step-list test drives the thing under
test, not a shortcut around it.

## Step vocabulary

Each step is a JSON object with `op`. A block is addressed with `row`
(an index into `session.rows`, resolved at execution time: 0 is the
title, 1 the first body block, -1 the last) or `id` (a literal block id).
Row indices are how a script addresses blocks that Enter created, whose
ids are random. If the row does not exist yet the runner waits for it,
up to 2 s, then fails the step.

- `type {text, gap_ms=0}` - gap 0 sends the whole string in one JS call;
  gap > 0 types one code point at a time with an in-app delay.
- `key {key}` - one of Enter, Backspace, Delete, ArrowUp, ArrowDown.
- `caret {offset}` - `Cm.setSelection`, a selection-only transaction,
  which does not emit `changes`.
- `clear`
- `delete_block {row}` / `move_up {row}` / `move_down {row}` - call the
  same `PageSession` methods the block menu's Del/Up/Down buttons call.
- `pause {ms}` - an app-side delay. This is how a test lands an action
  just before or after a debounce boundary, or makes a batch straddle two
  flushes, without any test-side sleep.

## Pacing and settle

`pace: "burst"` (default) runs steps back to back. `pace: "drained"`
waits, after every step, for the editor to have handled every event it
received and for one frame. A list that passes drained but fails burst
is a race, which is the point of having both.

`settle` (default on) waits after the last step for zero events in
flight, then two frames, then an idle batcher. Idle means the real 500 ms
debounce fired on its own - the runner never calls `flush()`, because
forcing a flush would change batch composition and hide exactly the
batching bugs these runs exist to find.

The reply is `{steps, settled, pace, stale_drops, inflight,
unhandled_keys}`. `unhandled_keys` lists any `key` step CodeMirror did
not route through the app.

## Event accounting

`E2eEditorRegistry.eventReceived()` is called on the WebView's JS thread
when an event arrives; `eventHandled()` in a `finally` once the
Main-thread handler has finished (not after the measure tail).
`inflightEvents()` is the difference. `noteStaleDrop()` is incremented by
every `handleChanges` branch that drops a change; in a test with no
remote editing a stale drop means CodeMirror and the Kotlin shadow have
diverged, so tests assert it is zero. Treat a firing counter as evidence
of a bug, not as a statistic.

## Things that bit during construction

- `withFrameNanos` needs a frame clock. `Dispatchers.Main` does not carry
  one; use `AndroidUiDispatcher.Main`.
- A call for a block id that has no WebView is dropped silently by `Cm`'s
  `withReady` queue, with no callback ever firing. The runner therefore
  waits for `Cm.hasEditor(id)` before any JS step. `Cm.isReady` (the
  editor page has loaded and `createEditor` has returned) is a different
  and stricter check, needed only by `await_page_ready`.
- `PageSession` mutates Compose state, so `delete_block` / `move_up` /
  `move_down` run on Main.
- Do not add sleeps inside Kotlin to make a test pass. App-side delays
  belong to `gap_ms` and `pause` semantics only.
- `focus_block` needs `viewFocused && cmFocused`, and `cmFocused` was always
  false until `cmBridge.hasFocus` existed (2026-12-06). On failure it logs
  `viewFocused`, `cmFocused` and `windowHasFocus` once, which separates "the
  window has no OS focus" from "the WebView has focus but CM6 does not".

## What this does not cover

Not covered: the marker menu page behind Marker Menu (Copy / Cut / Delete /
Group, and that they are greyed until there is a real selection). Its buttons
are in the same `MarkerCmp.kt` and record their boxes the same way, but only
Marker 1, Marker 2 and Clear are pressed in the suite. The marker commands go
straight to the actions, so the menu page is driven only by hand.

Typing into a block immediately after Enter creates it, through the real
IME. Since 2026-12-06 all blocks share one WebView, which keeps Android focus,
so the gap is one Compose frame plus a `createEditor` call instead of a
WebView boot. Letters typed in that gap still go to the old block's editor;
the real-IME phase of `test_003` is the check for it.
