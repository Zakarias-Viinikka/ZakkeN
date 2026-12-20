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
 * Apply one pointerdown: the user touched a block. Sets `current_target` and,
 * if a transition stole focus from the touch, gives it back.
 *
 * It does NOT touch ReceivingInput. A touch is not a click: a hold or a drag
 * lands here too, and neither may raise the keyboard. Only a click does:
 * editor_host.html is the one place that decides what a click is, and it reports
 * it as a `tap` event (cm.kt), which turns ReceivingInput on. The soft keyboard
 * itself is gated by ImeGatedWebView, so the WebView's own touch handling cannot
 * raise it either.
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
    // No ReceivingInput here: only a confirmed click turns the keyboard on.
    runOnNextFrame()
    // Only while the keyboard is receiving. With ReceivingInput off the host
    // WebView is deliberately not focusable (ImeGatedWebView), so there is no
    // focus to give back, and asking for it would be how a touch raised the
    // keyboard. A click turns ReceivingInput on and focuses the block itself.
    if (ReceivingInput.current() != null && !handle.hasFocus()) {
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