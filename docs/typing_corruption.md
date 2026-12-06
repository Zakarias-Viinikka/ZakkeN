# Fast typing corrupted block text, on both clients

Written 2026-12-01, checked against the code and against real runs the
same day. Both clients are fixed as of 2026-12-01, by the same page input
queue. Kept as the record of what the failure was, because it looks like a
dozen different bugs depending on which run you look at and the evidence
lives in logs that get deleted.

Type fast enough and press Enter, and the text that lands is not the text
that was typed. The cause was not the same on both.

## What it looks like

Android, typing `hello` into an empty block through the real IME: the
mirror sometimes holds `helol`, sometimes `hlloe`. Three of five runs at
one point. Through the in-app action runner, which types through the
same CodeMirror path without the IME, one block ended up holding
`hellohellohello` and the blocks after it held fragments (`hell`,
`ohellohello`).

Web, in `web_e2e/tester/tests/test_010_typing_matrix.py`, typing
`hello` then Enter ten times with no pauses into "Grocery list":

    ['Grocery list', 'Milkhello', 'Eggs', 'Bread', 'Butter', 'Coffee beans',
     'helloh', 'elloh', 'elloh', 'elloh', 'elloh', 'ellohel', 'lohel', 'lo', '']

Ten blocks reading exactly `hello` was the expectation. What happened:
the first `hello` appended into `Milk` because Enter did not split at
all, then characters landed against the wrong block or the wrong caret
position, some were re-inserted, and text from one block leaked into the
next.

## Android: the editor was pushed backwards by a stale copy (fixed)

Settled. The evidence is a temporary `E2EChanges` log that recorded, per
event, what CodeMirror held, what Kotlin's copy of the block text held,
and what got written to the database.

Two copies of the text existed. CodeMirror's document, and a Kotlin
shadow on `BlockRow` (`row.textFieldValue.text`) plus an
`AtomicReference` of "what CM6 currently holds". A change event arrived
on the WebView's JS thread, advanced the `AtomicReference` immediately,
and then queued a Main-thread handler to catch the shadow up. A Compose
effect watched the shadow and pushed it into CodeMirror with
`Cm.setText` whenever it differed from the atomic.

While a keystroke was in flight the shadow lagged CodeMirror. In that
window the effect could push the lagging shadow into CodeMirror, moving
the document and the caret backwards, and it also rewound the atomic, so
the next queued event was diffed against text the document no longer
had.

The failing block's trace, verbatim:

    base="h" changes=(1,1,"e") updated="he"      JS advanced to "he"
    applied=yes current="h" -> "he"             Main caught up
    base="h" changes=(2,2,"l") updated="hl"     base went BACK to "h"
    applied=no reason=stale current="he" base="h"
    setText wanted="h" report={"from":"hello","to":"h"}   CM clobbered

So: the atomic rewound to a stale value, the change was dropped as
stale, and then CodeMirror's document was overwritten with the stale
shadow.

A partial fix (a `BlockRow.syncedWithCm` field, a guard that skips the
push when the shadow came from CodeMirror, and a resync on every dropped
change) removed some of the drops but did not fix it. It is not in the
tree. The remaining corruption on that path was blocks acquiring
duplicated text (`hellohellohello`) and afterwards splitting at a caret
the user never had.

**The rule that comes out of this: a block's text must have one owner.**
If CodeMirror is the owner, Kotlin must never push a copy back into it
except when something outside typing changed the text, and it must never
keep a second copy that can be written from the wrong thread.

## Web: fixed by the page input queue (2026-12-01)

Was: input arrived before what it applies to existed. Enter created a
block, the built-in caret owner placed the caret on a later animation
frame, and the old "push `content` into CodeMirror whenever the two
texts differ" Effect could overwrite characters while that handoff was
in flight. `CaretOwner` was one global overwrite slot retried per frame,
so a keystroke arriving in that window landed in the old editor.

Fixed by routing every keystroke and every caret move through one queue.
`markdown_js/src/input_capture.js` swallows whitelisted keys at the
window in the capture phase and emits `cm_input`; `cm.rs` parses it; the
page input queue's owner orders the items; and `page_input_executor/`
applies each one only when its target block's editor is ready. CodeMirror
holds the text and `content` is now its mirror. Rust text enters an
editor by exactly one path, the one-way reconcile rule in
`page_input_executor/reconcile_editor_text_with_content_when_content_changed_from_outside.rs`.
`CaretOwner`, `caret_request.rs` and `caret_handlers_registry.rs` are
gone. See `docs/editor.md` for the current shape, and
`complex_state/page_input_queue/queued_input.rs` for the item set, the
target rule and the reconcile rule written platform-neutrally for the
Android mirror job.

What it cannot hold: IME composition. The letters still land wherever focus
is, and the commit is now also reported to the queue as
`editor_reported_text` (the editor's text and caret), so the queue learns the
editor moved even though the characters were never held. That report is an
addition, not a fix for lost text: the composed word already arrived through
the ordinary `changes` event, which is why real-IME typing reaches the app at
all. Dead keys produce no event of either kind and stay invisible. Undo/redo, paste, cut, select-all and mouse dragging stay native
and can reorder against queued items during a transition. Each typed
character crosses the JS/Rust boundary twice.

## Android: fixed by the same queue (2026-12-01)

Android mirrors web file for file: `complex_state/page_input_queue/` (the
item set, the target rule, the reconcile rule, one owner task and one
executor task) and `page_input_executor/` (one file per item kind), in
`android_app/app/src/main/java/z/zndroid/`. CodeMirror owns the text.
`row.textFieldValue.text` is its mirror and the `changes` event writes it;
the one path from Kotlin into the editor is the reconcile item, under the
same two-part rule as web's. The `LaunchedEffect(row.textFieldValue.text)`
push is gone, and `syncedWithCm` / `lastKnownText` are replaced by one mark
per block, `lastTextReportedByEditor`.

Mirroring was not translation. Web has a `content` signal and an explicit
caret mechanism; Android has a Compose state read from another thread and
an asynchronous bridge. Two pieces therefore have no web counterpart, and
both are described in `android_app/docs/INVENTED_ON_ANDROID.md`:
`ApplyEditorReportedText` writes nothing, because the report arrives before
the `changes` event that owns the mirror and moving the mark there would
make that event read as stale; and every bridge read is nullable, because
`getText` / `getSelection` / `getSnapshot` post to the WebView instead of
returning synchronously.

## Android: the executor cleared its own target (found 2026-12-06)

Was: typing a word into a block that Enter had just created put the first
character in the new block and every later character back in the block that
was just split, so a five-line list came out as `Milkggs`,
`Ereadutteroffee beans` and stray one-character blocks. Every word was wrong
in the same way, which is what pointed at the target rather than at the text.

The executor's target rule is web's: `current_target` changes only when an
item names a new block, and `null` means "leave it alone". Android's
`runExecutor` assigned the result unconditionally, and every typed character
returns null, so each character cleared the target. The character after it
then fell back to the block its keydown physically came from. Enter's caret
destination had set the target correctly, so only the first character of the
word after a split landed right.

The trace line that found it names both halves, `target_before` and
`target_after`, per item. Fixed by assigning only when the item names a
target. The queue's own rules did not change.

## What was ruled out

Android's `text_diff` was ruled out for this class: `PageBatcher`
faithfully writes what the diffs say, and the corrupt strings were
already corrupt in the Kotlin shadow before any diff was computed. The
2026-11-25 "save failed couldn't remove 3 items from an array" bug was a
different, already-fixed thing (see `MISSING_AND_STALE.md`).

The WebView's own focus handling was ruled out for the `helol` shape: a
separate bug, the caret flashing after a split, was caused by
`requestFocus` running before `Cm.setSelection`; that is fixed and is
not this.

## How to reproduce, today

Android: `cd ~/ProgStuff/ZakkeN/android_e2e && ./local_cargo.sh run`.
`test_003_typing.py` runs the timing matrix (typing plus Enter at a range of
gaps) and then the real-IME phase; `test_004_markers.py` builds a five-line
list in one burst, which is the shortest reproduction of both Android causes
above. The in-app runner is described in
`android_app/docs/E2E_ACTION_SYSTEM.md`.

Web: `cd ~/ProgStuff/ZakkeN/web_e2e && ./local_cargo.sh run -- -k
test_010`.

The matrix and both marker tests pass on Android as of 2026-12-06. Web has
been failing since at least 2026-12-06 on `cmBridge.hasFocus is not a
function`, which is a separate missing function (see
`android_app/docs/INVENTED_ON_ANDROID.md`) and not this corruption.
