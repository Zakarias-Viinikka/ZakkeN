package z.zndroid.page_input_executor

import android.util.Log
import z.zndroid.complex_state.page_input_queue.CaretPlace
import z.zndroid.complex_state.page_input_queue.ItemOutcome
import z.zndroid.complex_state.page_input_queue.getEditorHandleByEditorId

/**
 * Apply one tap on a block: sets `current_target` and puts the app's caret at
 * the tapped offset.
 *
 * A tap is ONE item carrying the caret place, so queued typing can never jump
 * ahead of it. The editor is never focused on Android (the app owns the caret
 * and selection), so placing it is only a selection change in CodeMirror; the
 * app-owned caret decoration follows the selection.
 *
 * It does NOT touch ReceivingInput: a tap that opens or closes the keyboard
 * does so at the tap event (cm.kt), at once, not when this item comes up.
 *
 * Returns the block the tap landed in, or null if it has no block.
 */
suspend fun applyUserPointedAtEditor(
    physicalEditorId: String,
    caret: CaretPlace,
): Pair<String?, ItemOutcome> {
    val handle = getEditorHandleByEditorId(physicalEditorId)
    if (handle == null) {
        Log.e(
            "PageInputExecutor",
            "page input executor: tap for editor $physicalEditorId which has no block; " +
                "dropping it and everything queued behind it",
        )
        return null to ItemOutcome.FailedAndQueuedInputShouldBeDropped
    }
    val placement = handle.placeCaretAtomically(caret)
    if (placement == null) {
        Log.e(
            "PageInputExecutor",
            "err_msg=block $physicalEditorId never answered a caret placement for a tap, " +
                "method=applyUserPointedAtEditor, " +
                "file=page_input_executor/ApplyUserPointedAtEditor.kt",
        )
        return handle.blockId to ItemOutcome.Finished
    }
    if (caret is CaretPlace.At && caret.utf16Pos != placement.pos) {
        Log.w(
            "PageInputExecutor",
            "page input executor: tap offset ${caret.utf16Pos} is beyond block " +
                "$physicalEditorId (len ${placement.docLen}); clamped to ${placement.pos}",
        )
    }
    return handle.blockId to ItemOutcome.Finished
}