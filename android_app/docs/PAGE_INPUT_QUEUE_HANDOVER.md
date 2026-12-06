# Page input queue: the Android mirror

Written 2026-12-01 before the work, rewritten the same day after it landed.
It now says what Android does, which of the open questions were decided and
how, and which traps the mirror has that web does not.

Checked again 2026-12-05 against the caret audit, the editing lock and the
failed-merge recovery.

Read it with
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
- `complex_state/EditingLock.kt` — `withEditingLock` and the raw setter;
  mirror of web's `complex_state/editing_lock.rs`, except it is a counter
  (see "The editing lock" below).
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

**The text push is gone; what replaced it is a trigger, not a push.** There is
no `LaunchedEffect(row.textFieldValue.text)` that writes into CM6. Web
guarantees "the app's text reaches the editor" with one Effect in
`markdown_conversion.rs`; Android's stand-in is a `snapshotFlow` in
`EditableBlock` watching `row.textFieldValue.text`, which — once that block's
editor is registered — pushes a `ReconcileBlockWithContent` item whenever the
row's text differs from `lastTextReportedByEditor`. It never writes into CM6
itself: the reconcile rule in the executor does that, and the editor still wins
when it has unreported text. `PageSession.applyRemoteRowsNow` keeps its own
explicit push; it is now redundant with the trigger, and harmless.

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

**A null target means "keep the current target", not "clear it".** Every item
kind except a caret placement returns no target, so writing the result back
unconditionally clears it after each typed character, and the next character
falls back to the editor its keydown came from — after a split, the block that
was just split. That was the last typing corruption (2026-12-06).

**`Cm.hasFocus` had no JS behind it until 2026-12-06.** It answered "no" for
everything, which made the caret log's `cmHasFocus` meaningless and turned the
pointerdown re-focus into dead code. See `INVENTED_ON_ANDROID.md`.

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

**Every structural method ends with exactly one caret call.** A path that
returns without one does not leave the caret slightly wrong, it stalls the
executor for `STRUCTURAL_DESTINATION_TIMEOUT_MS` (1 s) and freezes input. The
early returns in `onBackspaceAtStart`, in `onArrow` out of range, and in
`runStructuralIntent` for a row that is gone all end in `focusStay()` now. One
rule inside that is web's, not Android's choice: Backspace in an empty body
block directly under the title deletes that block and puts the caret at the end
of the title, refused when it is the page's only body block.

**Reconcile before applying input.** Typed text and key presses call
`reconcileBeforeInput` first, the same as web. Without it a stale editor stays
stale: the warning that used to be logged when the app's copy disagreed with
the editor changed nothing.

**The WebView takes Android focus after CodeMirror's selection is set.**
`setSelection`, then `focusKeepCaret`, then `requestAndroidFocus`. The other
order is the 2026-11-25 caret-twitch bug: the WebView's own focus handling runs
its own caret placement. Waits for a frame use `Choreographer`, not `delay(16)`.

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

## The editing lock

`complex_state/EditingLock.kt`, mirror of web's `complex_state/editing_lock.rs`
with one difference: a counter instead of a bool, so two overlapping merges
cannot unlock a page the other one is still using. `withEditingLock { }` takes
and releases it; the raw setter stays for parity.

The hazard is web's, and Android has it: `ApplyLetter.mergeBlobInTx` calls
`buildMergeBlob(..., open.boss)`, which mutates the open page's live yrs doc in
place inside the transaction. If that write fails, the doc holds a merge the db
rolled back. Typing under it is what the lock prevents, because the recovery
rebuilds the page and cannot run under a keystroke.

Who holds it: `ApplyLetter` around the whole open-page path — the flush before
the merge, the merge and its db write, and the refresh after it — but only when
the page is open (`withEditingLockIfPageIsOpen`). A letter for a page nobody is
looking at takes no lock; flipping editors to non-editable for it would drop
the soft keyboard under the user for nothing.

Who waits: `TypedText`, `KeyPress` and `EditorReportedText`, up to 5000 ms,
then log and apply anyway. `PlaceCaret` and `ReconcileBlockWithContent` never
wait, because a remote merge pushes its text while locked.

Editors go non-editable for the duration through `Cm.setEditable`, driven by
one Effect in `EditableBlock` keyed on readiness. One effect, not two: two
would each write `setEditable` and the last to run would win regardless of the
other.

## A merge that the db rejects

Web drops the page's yrs doc (`boss_of_yrs = None`) and lets the next read
rebuild it from `pages.blobbed_page`. Android's rebuild unit is the session, not
the doc, and `ViewPage` already knows how to rebuild one from the db on a
`reloadToken` change, so the recovery reuses that.

When a failure lands after the merge reached the open page's live doc and
before the db write committed, `ApplyLetter.discardingTheOpenPagesDocIfTheMergeFails`
marks the session with `markTheDocAsAheadOfTheDb()` and then calls
`requestRebuildFromDb()`, which is the same `onFailure` the batcher uses. The
mark is synchronous and happens first, before the dispatch to Main, because the
user may be leaving the page at that moment. Once marked:

- `destroyWithoutFlushAsync` destroys the batcher and the boss without writing
  what is queued;
- every flush that starts after the mark drops its queue (`PageBatcher.runOneFlush`
  checks the flag), so even a close that already chose the flushing path writes
  nothing;
- both `ViewPage`'s reload and `OpenPageRegistry.unregisterAndClose` take the
  no-flush path.

Why no flush: the queued entries were diffed against text the merge produced,
and that text is not in the db. Writing them would put edits into the db that
no other client has.

Two guards. The identity check `OpenPageRegistry.get(pageId) !== expected` says
"this page is still holding the session the merge ran against"; if it was
closed or already reloaded, there is nothing to discard. Cancellation counts as
a failure, because a cancelled merge leaves the doc ahead just the same, so the
recovery runs under `NonCancellable`. The original exception is always
rethrown: the letter is not acked, so the server redelivers it. The error popup
shows once per process.

Difference from web: web drops only the doc, so the rows and the caret stay.
Android rebuilds the whole session, so the page shows its loading state and the
caret and scroll position are lost.
