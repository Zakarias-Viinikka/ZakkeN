package z.zndroid.page_input_executor

import android.util.Log
import android.view.Choreographer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import z.zndroid.complex_state.page_input_queue.ItemOutcome
import z.zndroid.complex_state.page_input_queue.ReceivingInput
import z.zndroid.complex_state.page_input_queue.getEditorHandleByEditorId
import kotlin.coroutines.resume

/**
 * Apply one pointerdown: the user touched a block. Sets `current_target`, makes
 * this block the one the keyboard receives for, and, if a transition stole focus
 * from the tap, gives it back.
 *
 * Android-only addition: a tap on a block names the block the keyboard receives
 * for ([ReceivingInput]), and the executor is where that becomes Android focus.
 * Tapping the block that already has it just moves the caret; it does not close
 * the keyboard. Tapping outside every block turns it off.
 *
 * Mirror of `apply_user_pointed_at_editor` in
 * cqrs_state_synchronization/web_interface/src/page_input_executor/main_for_applying_queued_page_input_in_order.rs.
 *
 * Returns the block the tap landed in, or null if it has no block.
 */
suspend fun applyUserPointedAtEditor(physicalEditorId: String): Pair<String?, ItemOutcome> {
    val handle = getEditorHandleByEditorId(physicalEditorId)
    if (handle == null) {
        Log.e(
            "PageInputExecutor",
            "page input executor: pointerdown for editor $physicalEditorId which has no block; " +
                "dropping it and everything queued behind it",
        )
        return null to ItemOutcome.FailedAndQueuedInputShouldBeDropped
    }
    // One real frame (web waits for an animation frame), so the WebView's own
    // touch focus and selection work finishes. Focusing before that interferes
    // with the WebView's touch handling, and the selection is never touched here.
    // A tap on a block is what turns the keyboard on for it.
    ReceivingInput.turnOn(handle.blockId)
    runOnNextFrame()
    if (!handle.hasFocus()) {
        // A transition may have stolen focus from the tap. Same order as
        // placeCaretInBlockOnceItsEditorIsReady: CodeMirror's focus/selection
        // first, Android focus second. Android focus arriving first runs the
        // WebView's own caret placement and moves the caret (the 2026-11-25
        // "caret twitch" device bug).
        handle.focusKeepCaret()
        handle.requestAndroidFocus()
        // A WebView that had to take Android focus moves DOM focus to the page's
        // first focusable element, the title block (the 2026-12-13 bug). This
        // call is queued behind the request above, so it runs after it and puts
        // focus back where the caret is, the same as
        // placeCaretInBlockOnceItsEditorIsReady does.
        handle.focusKeepCaret()
    }
    return handle.blockId to ItemOutcome.Finished
}

/** Resolves on the next display frame. Choreographer needs the Main looper. */
suspend fun runOnNextFrame() {
    withContext(Dispatchers.Main) {
        suspendCancellableCoroutine<Unit> { cont ->
            val choreographer = Choreographer.getInstance()
            val callback = Choreographer.FrameCallback {
                if (cont.isActive) cont.resume(Unit)
            }
            choreographer.postFrameCallback(callback)
            cont.invokeOnCancellation { choreographer.removeFrameCallback(callback) }
        }
    }
}