package z.zndroid.page_input_executor

import android.util.Log
import z.zndroid.complex_state.page_input_queue.CaretPlace
import z.zndroid.complex_state.page_input_queue.ReceivingInput
import z.zndroid.complex_state.page_input_queue.waitForEditorHandle
import z.zndroid.markdown_conversion.Cm


/**
 * Apply one "put the caret in block X at place P" instruction.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/page_input_executor/place_caret_in_block_once_its_editor_is_ready.rs.
 *
 * Waits for the block's `EditorHandle` with [EDITOR_READY_TIMEOUT_MS] — a timeout
 * is a failure and the caller drops the queue. Reconciles first, then places the
 * caret, moves Android focus to the block's WebView, and reports where it landed.
 *
 * Offsets are UTF-16. `At(n)` is clamped to the text length, with a log when it
 * had to be.
 *
 * Android differences from web, all load-bearing:
 *  - The offset is computed INSIDE the page, in the same JS turn that sets the
 *    selection (`cmBridge.placeCaret`). Reading the text here and setting the
 *    selection later left a window in which a native letter landed and the
 *    selection was then forced back to an offset computed from older text. The
 *    one call also answers with the selection that resulted, so there is no
 *    separate read-back on the critical path.
 *  - `Cm.focusKeepCaret` takes no callback. It does not need one: every call into
 *    one WebView goes through the same post queue, so any later read or write is
 *    ordered after it. The focus read-back is a diagnostic behind
 *    [TRACE_PAGE_INPUT], not a completion signal, and nothing waits for focus.
 *  - The block is its own WebView. Placing CodeMirror's selection does not move
 *    Android focus, so the IME keeps typing into the old block. The WebView has to
 *    take Android focus too, and that has to happen AFTER the selection is set,
 *    or the WebView's own focus handling moves the caret back (the "caret twitch
 *    after split" device bug, 2026-11-25).
 *  - Placing a caret names the block the keyboard receives for ([ReceivingInput]).
 *    A tap does the same, and a tap outside every block turns it off; a block
 *    becoming ready does not.
 */
sealed class PlaceCaretResult {
    object Placed : PlaceCaretResult()

    /** The block's editor never became reachable. */
    object TargetEditorNeverBecameReady : PlaceCaretResult()
}

suspend fun placeCaretInBlockOnceItsEditorIsReady(
    blockId: String,
    place: CaretPlace,
): PlaceCaretResult {
    val handle = waitForEditorHandle(blockId, EDITOR_READY_TIMEOUT_MS)
    if (handle == null) {
        // A caret request is not input. Nobody typed anything, so nothing is
        // lost by not placing it, and a burst of typing is not what is behind
        // this item. Raising the "typing could not be delivered" popup here
        // would be a lie, and a headless session (a dev check, no open page)
        // would hit it every time it split or pasted.
        //
        // Still a failure for the queue's purposes: the item reports
        // FailedAndQueuedInputShouldBeDropped so nothing queued behind a caret
        // that cannot be placed is applied to the wrong block either.
        Log.w(
            "PageInputExecutor",
            "page input executor: block $blockId never registered an editor within " +
                "$EDITOR_READY_TIMEOUT_MS ms, so no editor exists to place the caret in; " +
                "the caret stays where it is and the rest of the burst is dropped",
        )
        return PlaceCaretResult.TargetEditorNeverBecameReady
    }

    when (reconcileEditorTextWithContentWhenContentChangedFromOutside(handle)) {
        is ReconcileOutcome.EditorIsAhead -> Log.e(
            "PageInputExecutor",
            "page input executor: block $blockId had unreported text before a caret " +
                "placement; placing the caret against the editor's own text",
        )
        is ReconcileOutcome.Failed -> Log.e(
            "PageInputExecutor",
            "page input executor: reconcile failed for block $blockId before placing the caret",
        )
        else -> {}
    }

    // Selection first, Android focus second. The WebView gaining focus runs its
    // own caret placement; arriving after CM's selection is set, it finds the
    // editor already focused and leaves the caret alone.
    val placement = handle.placeCaretAtomically(place)
    if (placement == null) {
        Log.e(
            "PageInputExecutor",
            "err_msg=block $blockId never answered a caret placement, " +
                "method=placeCaretInBlockOnceItsEditorIsReady, " +
                "file=page_input_executor/PlaceCaretInBlockOnceItsEditorIsReady.kt",
        )
        return PlaceCaretResult.TargetEditorNeverBecameReady
    }
    val pos = placement.pos
    if (place is CaretPlace.At && place.utf16Pos != pos) {
        Log.w(
            "PageInputExecutor",
            "page input executor: caret offset ${place.utf16Pos} is beyond block " +
                "$blockId (len ${placement.docLen}); clamped to $pos",
        )
    }

    // A caret request is the user asking for the caret, so it names the block the
    // keyboard receives for. Two things ask: a tap (already turned on by the
    // pointerdown item) and a structural action — a split, a merge, arrow nav,
    // the fresh-page focus. Typing into a block the split just created has to
    // reach the IME, so the split's destination turns it on too. Nothing else
    // does: a block becoming ready, a remote merge and a reconcile all leave the
    // keyboard alone.
    // Order matters now that the host WebView is only focusable while the gate
    // is on: turnOn queues imeGateOpened, which takes Android focus. CodeMirror's
    // DOM focus has to be set BEFORE that, or the WebView gaining focus runs its
    // own caret placement / hands DOM focus to the title (the 2026-11-25 caret
    // twitch, back as lost letters after a split). Same order on the wire as
    // before the focus gating: CM focus, Android focus, CM focus again.
    handle.focusKeepCaret()
    ReceivingInput.turnOn(blockId)
    handle.requestAndroidFocus()
    // A WebView that had to take Android focus moves DOM focus to the page's
    // first focusable element. This call goes through the same post queue as the
    // request above, so it runs after it and puts focus back where the caret is.
    handle.focusKeepCaret()
    // The scroll lives here, not on the block's focus event. A tap focuses a
    // block too, and scrolling on every focus made each tap jump the page once
    // the keyboard shrank the viewport (2026-12-12). Caret placement is what
    // split, merge, delete and arrow-nav end with, so they still bring the new
    // block into view.
    Cm.scrollBlockIntoView(blockId)

    val landed = placement.anchor == pos && placement.head == pos
    Log.i(
        "PageInputExecutor",
        "caret placement block=$blockId pos=$pos docLen=${placement.docLen} " +
            "selection=(${placement.anchor}, ${placement.head}) landed=$landed",
    )
    if (!landed) {
        Log.w(
            "PageInputExecutor",
            "page input executor: caret placement in block $blockId read back as " +
                "(${placement.anchor}, ${placement.head}), expected ($pos, $pos)",
        )
    }
    // The focus read-back costs a bridge round trip, so it only runs when tracing.
    if (TRACE_PAGE_INPUT) {
        Log.i(
            "PageInputExecutor",
            "caret placement block=$blockId cmHasFocus=${handle.hasFocus()}",
        )
    }

    return PlaceCaretResult.Placed
}