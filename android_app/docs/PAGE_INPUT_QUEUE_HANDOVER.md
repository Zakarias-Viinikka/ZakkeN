# Page input queue: the Android mirror

Written 2026-12-01 before the work, rewritten the same day after it landed.
It now says what Android does, which of the open questions were decided and
how, and which traps the mirror has that web does not.

Checked again 2026-12-05 against the caret audit, the editing lock and the
failed-merge recovery. Updated 2026-12-13 for atomic reads and caret placement,
`beforeinput` capture of letters and newlines, and the target that outlives
idle — see `INVENTED_ON_ANDROID.md` and the 2026-12-13 entry in
`cqrs_state_synchronization/AI_UPDATES_THIS_DOC_EVERY_SESSION.md`.

Updated 2026-12-20: the composing-key switch and the orphan line break (the
2026-12-13 paragraph below said the line break was always a duplicate; it is
not when the keydown was skipped). See the "IME composition" section.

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

The Android e2e test for the 2026-12-13 bug is
`android_e2e/tester/tests/test_010_enter_then_letter.py`: twelve
`input text d` + `input keyevent 66` injected as one device-side burst, no adb
round trip between them, nothing naming a block for the letter. Run it with
`E2E_ALLOW_DEV_SERVER=1 ./local_cargo.sh run -- -k test_010`.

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
(`getText`, `getSelection`, `getSnapshot`, `getFullSnapshot`, `hasFocus`,
`completionOpen`) take a callback and are nullable with a 2 s timeout,
`CM_BRIDGE_READ_TIMEOUT_MS`. Writes (`setText`, `setSelection`,
`focusKeepCaret`) have no callback and no completion signal, so a read-back is
the only proof a write landed. `setSelection` clamps silently and
`focusKeepCaret` no-ops when the editor is gone.

**Several reads are several documents.** Each bridge read is a round trip, so
reading the cursor in one call and the text in the next lets native input land
between them and the decision applies one document's cursor to another's text.
That was the 2026-12-13 Enter bug. `cmBridge.getFullSnapshot` answers anchor,
head, doc length, range count, completion state and the text from one
`EditorState` and a key is decided from that alone. `cmBridge.placeCaret` does
the same for caret placement: the offset is computed inside the page in the
turn that dispatches the selection, and the resulting selection comes back with
it, so there is no separate read-back on the critical path. Prefer one call that
answers everything over two that are each correct alone.

**Never read a null as an empty string.** An editor that did not answer and
an empty block are different things, and writing the first back as the second
destroys text.

**A null target means "keep the current target", not "clear it".** Every item
kind except a caret placement returns no target, so writing the result back
unconditionally clears it after each typed character, and the next character
falls back to the editor its keydown came from — after a split, the block that
was just split. That was the 2026-12-06 typing corruption.

**The target also outlives `QueueWentIdle`** (2026-12-13). A letter captured
just before a split's caret placement carries the block that was split as its
physical editor and can reach the queue after the ack, i.e. after idle.
Clearing the target there sent it back to the block that had just been split,
which is what produced `dd` bodies. It is replaced by the next pointerdown or
caret destination, and `resolveTargetBlockId` falls back to the physical editor
when the target's handle is gone.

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
`placeCaretAtomically`, then `focusKeepCaret`, then `requestAndroidFocus`, then
`focusKeepCaret` again. The other order is the 2026-11-25 caret-twitch bug: the
WebView's own focus handling runs its own caret placement. Waits for a frame use
`Choreographer`, not `delay(16)`.

**A WebView that is asked for Android focus it already has hands DOM focus to
the page's first focusable element** — the title block — so the next letter
lands there. `requestAndroidFocus` returns early when `webView.hasFocus()`. The
WebView is shared by every block, so in the steady state it already has focus
and this costs nothing. That was half of the 2026-12-13 Enter bug.

## IME composition

Composition cannot be held and replayed. The letters land wherever focus is,
and the queue gets a report (`EditorReportedText`) instead. That report is not
the only route for a composed word: the same transaction emits an ordinary
`changes` event, which is why real-IME text reaches the app at all. Capture
therefore ignores keydowns with no `code` while a composition is open, and
`typedTextFor` returns null during one — the soft keyboard delivers early
letters as plain keydowns with `code: ""` before `compositionstart`, and
without that guard each letter arrives twice.

**Outside a composition, letters are captured too** (2026-12-13). A soft
keyboard's non-composition path and `adb input text` send no usable keydown, so
`typedTextFor` left them to the browser and they were inserted natively the
moment they arrived, racing a split's caret placement. `input_capture.js` now
listens for `beforeinput` in the capture phase: a non-composing `insertText`
becomes the ordinary `typed_text` item, with `preventDefault` and
`stopPropagation` (CodeMirror handles `beforeinput` on its own contenteditable
and would otherwise insert it a second time). The queue is the only writer of
typed text outside composition.

Guard on `e.isComposing`, never on the module-level `composing` flag: that flag
is sticky, a `compositionstart` with no matching `compositionend` leaves it
true for the rest of a burst, and gating on it left half the letters native.

`insertLineBreak` is prevented the same way. It is the browser's default
newline for an Enter keydown `onWindowKeydown` skipped because it read the key
as composing; left native it landed in a block outside the queue, and a newline
inside a block moves where the next Enter splits, so the letter after it went
into a block that already held one. (2026-12-20) That default is a duplicate
only when the Enter keydown was claimed. When the keydown was skipped (the
browser marked it composing, `isComposing` or keyCode 229) the line break is
the only copy of that Enter, and preventing it is how the Enter vanished —
`test_010_enter_then_letter.py` lost one Enter about half the time. The fix is
an Android-only switch in `input_capture.js`,
`cmBridge.setClaimReportedKeysEvenWhileComposing(true)`, off by default so web
is unchanged; `cm.kt`'s `onPageFinished` turns it on just before
`setInputCaptureEnabled(true)`. With it on:

- A keydown for a `REPORTED_KEYS` key is claimed before the composing check.
  The logical key is `e.key` if it is a reported key, otherwise `e.code` mapped
  (Enter/NumpadEnter, Backspace, Delete, arrows, Home, End) when `e.key` is
  `Process`/`Unidentified`/empty or keyCode 229. A printable letter read as
  composing is still left to the IME.
- The editor id falls back, when the event target has no editor id and is not
  an input/textarea/contenteditable, to the last editor id a handler saw that
  is still in the document (focus in limbo during a split).
- `insertLineBreak`, `insertParagraph` and an `insertText` whose data holds a
  newline are always prevented, even while composing. One credit flag says an
  Enter keydown was claimed and its native default has not arrived: the next
  newline is its duplicate and is dropped. Without the credit, a newline is an
  Enter whose keydown the browser never gave us, and becomes a `key_press`
  Enter. The credit is cleared by any keydown, any keyup, any other
  `beforeinput`, any pointerdown. Event order decides it, never a timer.

Residual risk: this cannot be tested against a real soft keyboard on the
emulator. On a phone the split may happen while the IME still holds a
composing region, and the editor snapshot may not yet contain uncommitted
composing text; try Enter mid-word on the phone. Soft keyboards send an empty
`e.code`, so the code fallback will not claim their events, which limits the
exposure to keydowns that already say `key=Enter`.

**Instrumenting the listener changes the result.** A `console.log` per
`beforeinput` crosses the JS bridge and slows the loop enough to make a timing
test pass. Count events in JS and dump the counters once per Enter instead.
The 2026-12-20 Enter hunt used an in-page ring buffer drained from Kotlin on
`QueueWentIdle` (temporary, removed after the fix); that is the way to trace
capture without perturbing it.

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

## The keyboard opens on a click, not on a touch (2026-12-20)

SUPERSEDED 2026-12-24 by the next section: the editor no longer has a system
IME at all, so nothing here about `ImeGatedWebView`, the insets watcher or
`input_capture.js` on Android holds any more. The click rule itself still does.

Rule: "a click is a click; if not click, don't click." A hold, a drag or a
scroll never raises, lowers or otherwise changes the soft keyboard.

- Click detection lives in ONE place, `assets/markdown_web_output/editor_host.html`
  (the click classifier above the double-tap guard): primary pointer, at most 12 px
  of movement, pointerup within 500 ms. `pointercancel` (the browser's scroll) is
  not a click. A click on an editor reports `tap`; outside every block it reports
  `tap_outside`; on the page's own controls (:: handle, group toggle, bubble) or a
  block's padding it reports nothing. An editor click is applied 300 ms after
  lift and a new touch in that window cancels it (double tap = special menu).
- `input_capture.js` is unchanged (web unchanged). Its `pointer_down` item still
  sets `current_target` and restores Android focus, but `ApplyUserPointedAtEditor`
  no longer calls `ReceivingInput.turnOn`.
- The WebView cannot raise the IME by itself any more: the host is an
  `ImeGatedWebView` that is NOT FOCUSABLE (and not focusable in touch mode)
  while `ReceivingInput.current()` is null, and its `onCreateInputConnection`
  returns null as a second line. A null input connection alone was not enough:
  Chromium raises the IME on any touch it can focus (2026-12-20, test_021).
  `ReceivingInput.onChange` (off<->on only) makes it focusable, takes Android
  focus, `restartInput` and shows the keyboard; off makes it non-focusable
  (drops focus) and hides. Structural placement (split, merge, arrows, fresh
  page) still calls `turnOn` and still raises the keyboard. `ViewPage` hides the
  IME if insets show it while the gate is closed and no menu is open.
- The keyboard must not compose (2026-12-20, `ImeGatedWebView.onCreateInputConnection`):
  the IME re-attaches on every focus move (a split's caret placement focuses the
  new block) and the stock WebEditText input type starts a composing region
  (`compositionstart`) with no key pressed. `cm_bridge.js` leaves composing input
  to the browser, so letters that arrive while its `composing` flag is set are
  not captured and land wherever focus is when the IME commits them (test_008:
  every word after an Enter had only its first letter, the rest landed a block
  late). `outAttrs.inputType` is set to `TYPE_CLASS_TEXT |
  TYPE_TEXT_VARIATION_VISIBLE_PASSWORD | TYPE_TEXT_FLAG_NO_SUGGESTIONS` and
  `IME_FLAG_NO_PERSONALIZED_LEARNING`, which makes the IME commit one character
  at a time and never compose. Cost: CJK input (no composing region, no
  candidate conversion).
- The gate follows the IME both ways (`ViewPage`, a `snapshotFlow` on
  `WindowInsets.ime`). If the IME appears while the gate is closed and no menu
  is open, it is hidden. If the IME goes from visible to hidden while the gate
  is on (the user hid it with the system back gesture, which the app gets no
  other signal for), `ReceivingInput` is turned off, so the next hold cannot
  raise the keyboard natively (fixed 2026-12-20 after a phone test). The hide
  is only acted on after a 300 ms settle so a split's `restartInput` coming
  back does not close the gate; a visible IME never closes it.

## 2026-12-24 The in-app keyboard and the app-owned caret

The system IME is gone from the editor (see `in_app_keyboard.md`). What this
changes for the queue:

- Keys come from the Compose keyboard through `sendKeyboardInput(blockId,
  KeyboardInput)`: `TypedText` -> `pushTypedText`, `KeyPress` (Enter,
  Backspace, Delete) -> `pushKeyPress`. Nothing is captured from the WebView
  on Android; `input_capture.js` stays shared with web and is not enabled
  here. `EditorReportedText` has no producer.
- A tap is ONE item: `UserPointedAtEditor(physicalEditorId, CaretPlace)`
  (`pushUserPointedAtEditor(id, place)`), so a caret can never jump ahead of
  queued typing. `ApplyUserPointedAtEditor` sets the target and places the
  caret; it does not touch `ReceivingInput` and focuses nothing (the editors
  are never editable or focused; the app caret is a CM decoration).
- `ReceivingInput` (Compose state: `current`, `isVisible`, `turnOn`,
  `turnOff`) is both "which block receives" and "keyboard panel up". It is
  updated at the tap event in `cm.kt`: a tap turns it on (or keeps it on),
  another block moves there, tap outside turns it off, a structural `PlaceCaret`
  turns it on.
- `QueuedInput.Marker` (`pushMarkerAndReturnItsSeq`) is a no-op item for the
  e2e harness: `seqOfTheLastAppliedItem` (AtomicLong in
  `page_input_executor/`) is set as each item finishes, so the harness waits on
  a marker's seq instead of guessing.
- The executor is otherwise unchanged: `currentTarget` stickiness, the
  snapshot-based `decide`, replay through `replayKeyToCm` (readOnly stays false
  on the non-editable editors, so the key handlers still run).
