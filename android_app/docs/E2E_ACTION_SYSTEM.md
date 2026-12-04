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
- `app/src/main/java/z/zndroid/markdown_conversion/cm.kt` - the
  `userType` / `userKey` / `userClear` / `hasFocus` wrappers.
- `cqrs_state_synchronization/web_interface/markdown_js/src/editor.js` -
  the JS side. `update.sh` copies the built bundle into
  `assets/markdown_web_output/cm_bridge.js`.
- `e2e_android_tests/tester/support/android/app.py` - the Python client:
  `run_steps`, `await_page_ready`, `await_block_text`, `editor_state`,
  and the step builders `type_step`, `key_step`, `caret_step`,
  `clear_step`, `delete_block_step`, `move_up_step`, `move_down_step`,
  `pause_step`.

`run_steps`, `await_page_ready`, `await_block_text`, `editor_state` and
`focus_block` are in `E2eReceiver.LONG_COMMANDS`: the receiver calls
`pending.finish()` immediately and lets the coroutine write the reply
file. Holding a `goAsync` broadcast open for seconds risks the broadcast
watchdog. The tester polls for the file either way.

## The JS hooks

`cmBridge.userType(id, text)` and `cmBridge.userKey(id, key)` dispatch real
`KeyboardEvent`s on the editor's content DOM, one per code point (via
`Array.from`, so surrogate pairs are not split), with a `code` synthesised
from the key. Dispatching rather than calling into CodeMirror is deliberate:
the window's capture-phase listener in `input_capture.js` sees them, so the
input goes through the page input queue exactly as a finger's does, and the
executor decides and replays the key against a snapshot taken at apply time.
`userClear(id)` replaces the document through a normal user transaction.
`hasFocus(id)` is `view.hasFocus`.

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

## What this does not cover

Typing into a block immediately after Enter creates it, through the real
IME, so that the keystroke goes to the new block. Each block is its own
WebView with its own page load, and Android's focus does not move to the
new block until that WebView exists and takes focus. The step-list tests
sidestep this by addressing rows explicitly and queueing through
`withReady`. It is an inherent limit of one WebView per block, not a bug
to fix here.
