# Fast typing corrupts block text, on both clients

Written 2026-12-01, checked against the code and against real runs the
same day.

Type fast enough and press Enter, and the text that lands is not the
text that was typed. Both clients do it. The cause is not the same on
both. This file exists because the failure looks like a dozen different
bugs depending on which run you look at, and the evidence for what it
actually is lives in logs that get deleted.

## What it looks like

Android, typing `hello` into an empty block through the real IME: the
mirror sometimes holds `helol`, sometimes `hlloe`. Three of five runs at
one point. Through the in-app action runner, which types through the
same CodeMirror path without the IME, one block ended up holding
`hellohellohello` and the blocks after it held fragments (`hell`,
`ohellohello`).

Web, in `complete_e2e/tester/tests/test_010_typing_matrix.py`, typing
`hello` then Enter ten times with no pauses into "Grocery list":

    ['Grocery list', 'Milkhello', 'Eggs', 'Bread', 'Butter', 'Coffee beans',
     'helloh', 'elloh', 'elloh', 'elloh', 'elloh', 'ellohel', 'lohel', 'lo', '']

Ten blocks reading exactly `hello` was the expectation. What happened:
the first `hello` appended into `Milk` because Enter did not split at
all, then characters landed against the wrong block or the wrong caret
position, some were re-inserted, and text from one block leaked into the
next.

## Android: the editor was pushed backwards by a stale copy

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
keep a second copy that can be written from the wrong thread. The
current Android shape is two copies. Web has one, and Android's job is
to mirror it (see below).

## Web: input arrives before what it applies to exists

Not settled. The web run's damage is consistent with a different
mechanism: the first Enter did not split, and later characters landed
against a stale caret. In web's shape the `content` signal is the single
owner and the editor is only pushed from it when the two differ, so the
Android mechanism is not obviously available there. What is available is
`CaretOwner` and `complex_state/caret/caret_request.rs`: one global
"put the caret here" slot, retried next frame, cleared by serial. Enter
creates a block, queues a caret request, and the next keystroke can
arrive before that request has been handled and before the new block's
editor has registered a caret handler.

That is the same class as Android's remaining symptom: user input
arriving before the thing it should apply to is ready. See
`docs/editor.md` for how the current caret path works.

The decided direction (2026-12-01, from the human): user input stops
going straight into CodeMirror. It goes into a per-page input queue that
is the single middle layer between "the user did a thing" and "that
thing happened", and a queue worker applies each item once its target
block exists, is mounted, and its caret is where the previous item left
it. All intents go through it: typed characters, Enter, Backspace,
Delete, arrows and caret moves.

The queue follows the human's owner+handle pattern from
`docs/coding_style.md`. A plan for it was commissioned and has not
landed. Do not implement it before the plan exists.

Once web changes, Android mirrors it. Android is not a copy of web here
today: web has a `content` signal plus an explicit caret handler, Android
has a Kotlin shadow plus a push whenever the two differ. Mirroring means
reshaping Android's editor path, not translating files.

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

Android: `cd ~/ProgStuff/ZakkeN/e2e_android_tests && ./local_cargo.sh
run -- -k test_008` (in-app action runner, typing matrix over several
gaps) or `-k test_007` (real IME, fifteen rounds). The in-app runner is
described in `android_app/docs/E2E_ACTION_SYSTEM.md`.

Web: `cd ~/ProgStuff/ZakkeN/complete_e2e && ./local_cargo.sh run -- -k
test_010`.

Both fail today. A run that passes is a finding worth recording, not a
reason to close this file.
