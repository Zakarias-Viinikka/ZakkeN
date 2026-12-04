# Page input queue: the Android mirror

Written 2026-12-01 before the work, rewritten the same day after it landed.
It now says what Android does, which of the open questions were decided and
how, and which traps the mirror has that web does not. Read it with
`docs/typing_corruption.md` and, for the rules written platform-neutrally,
`cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/queued_input.rs`.

## The shape

Two packages under `app/src/main/java/z/zndroid/`, one file per web file:

- `complex_state/page_input_queue/` — `QueuedInput.kt` (the item set, the
  caret types, the owner/executor messages), `PageInputQueueMain.kt`
  (`spawnTaskAndGetHandles`, the `plexget`/`plexset` pair, shutdown),
  `TaskThatOwnsThePageInputQueue.kt` (the owner task),
  `PageInputQueueCallerHandle.kt`, `PageInputQueueExecutorHandle.kt`,
  `EditorHandle.kt` (one per block), `EditorHandlesRegistry.kt` (the block id
  to handle map, plus `EditorHandleToken`), `Focus.kt` (`focusAtStart` /
  `focusAtEnd` / `focusAtPos` / `focusStay`).
- `page_input_executor/` — `MainForApplyingQueuedPageInputInOrder.kt` and
  one file per item kind: `ApplyTypedTextToTheTargetEditor.kt`,
  `PlaceCaretInBlockOnceItsEditorIsReady.kt`,
  `ReconcileEditorTextWithContentWhenContentChangedFromOutside.kt`,
  `ApplyEditorReportedText.kt`, `ApplyUserPointedAtEditor.kt`.

The queue is app-wide, spawned in `MainApplication.onCreate` before the DB is
initialised and before `Cm.setInputCaptureEnabled(true)`. One executor
coroutine runs for the life of the process.

## The decisions the handover left open

**App-wide, not per-session.** Web's reason is that two pages can be open at
once. Android shows one page, but an item can outlive the page that queued it
(a reconcile against a block whose page was just left must fail rather than
apply to whatever took its place), and the registry already answers "is this
block still registered". One queue in `MainApplication` costs nothing and
keeps the target rule honest.

**Keys are swallowed and replayed at apply time.** `CmHost.postEvent` still
answers consume-or-not synchronously, because CodeMirror needs that answer in
the same turn. What changed is who decides: capture emits the raw input, the
queue takes it, and the executor calls `decide` against a snapshot taken when
the item comes up, then replays the key through `Cm.replayKeyToCm`. So
`decide` is no longer answering on the JS thread.

**Three text marks collapsed to one.** `syncedWithCm` and `lastKnownText` are
gone. `BlockRow.lastTextReportedByEditor` is the only mark, an
`AtomicReference` written by the `changes` handler on the Main thread.

**The text effect is gone.** There is no `LaunchedEffect(row.textFieldValue.text)`
and no push. The `changes` event writes the row; the reconcile item is the
only path from Kotlin into `Cm.setText`.

## Traps the mirror has that web does not

Every `Cm.*` call is asynchronous: it posts to the WebView and returns. Reads
(`getText`, `getSelection`, `getSnapshot`, `hasFocus`, `completionOpen`) take
a callback and are nullable with a 2 s timeout, `CM_BRIDGE_READ_TIMEOUT_MS`.
Writes (`setText`, `setSelection`, `focusKeepCaret`) have no callback and no
completion signal, so a read-back is the only proof a write landed.
`setSelection` clamps silently and `focusKeepCaret` no-ops when the editor is
gone.

**Never read a null as an empty string.** An editor that did not answer and
an empty block are different things, and writing the first back as the second
destroys text.

**`ApplyEditorReportedText` writes nothing.** The report arrives *before* the
`changes` event that follows it. Web moves `last_text_reported` here; doing
that on Android would make `handleChanges` read the incoming change against a
copy the app has not applied yet and drop it as stale — the corruption the
queue exists to remove. The item traces and returns.

**`handleChanges` serialises per block.** Five change events can arrive at
once on the Main thread, all reading `current` as the same stale value; a
`Mutex` per block makes them land in order. Without it the log reads five
identical lines.

**Test hooks go through capture.** `userType` / `userKey` in `editor.js`
dispatch real `KeyboardEvent`s on the content DOM with a synthesised `code`,
so they take the same path a finger does. They used to call into CodeMirror
directly, which meant every step-list test exercised a path no user takes.

## IME composition

Composition cannot be held and replayed. The letters land wherever focus is,
and the queue gets a report (`EditorReportedText`) instead. That report is not
the only route for a composed word: the same transaction emits an ordinary
`changes` event, which is why real-IME text reaches the app at all. Capture
therefore ignores keydowns with no `code` while a composition is open, and
`typedTextFor` returns null during one — the soft keyboard delivers early
letters as plain keydowns with `code: ""` before `compositionstart`, and
without that guard each letter arrives twice.

Dead keys produce no event of either kind. Undo/redo, paste, cut, select-all
and dragging stay native.