package z.zndroid.page_input_executor

import android.util.Log
import kotlinx.coroutines.delay
import z.zndroid.complex_state.page_input_queue.ItemOutcome
import z.zndroid.complex_state.page_input_queue.getEditorHandleByEditorId

/**
 * Apply one pointerdown: the user touched a block. Sets `current_target` and, if
 * a transition stole focus from the tap, gives it back.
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
    // One frame, so the WebView's own touch focus and selection work finishes.
    // Focusing before that interferes with the WebView's touch handling, and the
    // selection is never touched here.
    delay(16)
    if (!handle.hasFocus()) {
        // A transition may have stolen focus from the tap.
        handle.requestAndroidFocus()
        handle.focusKeepCaret()
    }
    return handle.blockId to ItemOutcome.Finished
}
