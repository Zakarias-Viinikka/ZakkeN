package z.zndroid.MainPages.ViewPage

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import z.zndroid.complex_state.page_input_queue.KeyModifiers
import z.zndroid.complex_state.page_input_queue.SelectionPopup
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle
import z.zndroid.markdown_conversion.Cm

//! What the word/selection popup (copy, cut, select all) does. The selection
//! lives in CodeMirror (the app's own caret and selection marks draw it); the
//! popup only reads/writes it and, for cut, pushes a Delete through the queue.

/** Copy the selected range of the block to the clipboard. */
suspend fun mainForCopyingAppSelection(context: Context) {
    val sel = SelectionPopup.selection ?: return
    val text = Cm.getText(sel.blockId)
    if (text == null) {
        android.util.Log.e(
            "SelectionActions",
            "err_msg=block ${sel.blockId} never answered with its text, so nothing was " +
                "copied, method=mainForCopyingAppSelection, " +
                "file=MainPages/ViewPage/main_for_selection_actions.kt",
        )
        return
    }
    val from = sel.from.coerceIn(0, text.length)
    val to = sel.to.coerceIn(from, text.length)
    val manager = context.getSystemService(ClipboardManager::class.java)
    if (manager == null) {
        android.util.Log.e(
            "SelectionActions",
            "err_msg=no ClipboardManager, so the selection was not copied, " +
                "method=mainForCopyingAppSelection, " +
                "file=MainPages/ViewPage/main_for_selection_actions.kt",
        )
        return
    }
    manager.setPrimaryClip(ClipData.newPlainText("Selection", text.substring(from, to)))
}

/** Copy the selection, then delete it through the queue (a Delete key press). */
suspend fun mainForCuttingAppSelection(context: Context) {
    val sel = SelectionPopup.selection ?: return
    mainForCopyingAppSelection(context)
    val caller = plexgetPageInputQueueCallerHandle()
    if (caller == null) {
        android.util.Log.e(
            "SelectionActions",
            "err_msg=page input queue is not running, so the cut did not remove the " +
                "selection, method=mainForCuttingAppSelection, " +
                "file=MainPages/ViewPage/main_for_selection_actions.kt",
        )
        return
    }
    caller.pushUserPointedAtSelection(sel.blockId, sel.from, sel.to)
    caller.pushKeyPress(sel.blockId, "Delete", KeyModifiers())
    SelectionPopup.hide()
}

/** Select the whole block in the editor; the popup follows the new range. */
suspend fun mainForSelectingAllInTheBlock() {
    val sel = SelectionPopup.selection ?: return
    val text = Cm.getText(sel.blockId)
    if (text == null) {
        android.util.Log.e(
            "SelectionActions",
            "err_msg=block ${sel.blockId} never answered with its text, so select all " +
                "did nothing, method=mainForSelectingAllInTheBlock, " +
                "file=MainPages/ViewPage/main_for_selection_actions.kt",
        )
        return
    }
    val caller = plexgetPageInputQueueCallerHandle()
    if (caller == null) {
        android.util.Log.e(
            "SelectionActions",
            "err_msg=page input queue is not running, so select all did nothing, " +
                "method=mainForSelectingAllInTheBlock, " +
                "file=MainPages/ViewPage/main_for_selection_actions.kt",
        )
        return
    }
    caller.pushUserPointedAtSelection(sel.blockId, 0, text.length)
    SelectionPopup.update(0, text.length)
}

/** Type the clipboard's text over the selection, or at the caret, through the queue. */
suspend fun mainForPasting(context: Context) {
    val sel = SelectionPopup.selection
    val blockId = sel?.blockId
        ?: z.zndroid.complex_state.page_input_queue.ReceivingInput.current()
        ?: return
    val clip = context.getSystemService(ClipboardManager::class.java)?.primaryClip
    val pasted = clip?.takeIf { it.itemCount > 0 }
        ?.getItemAt(0)?.coerceToText(context)?.toString()
        ?.replace("\r\n", "\n")?.replace('\r', '\n')
    val caller = plexgetPageInputQueueCallerHandle()
    if (pasted.isNullOrEmpty() || caller == null) {
        android.util.Log.e(
            "SelectionActions",
            "err_msg=nothing was pasted into block $blockId: empty clipboard or " +
                "no input queue, method=mainForPasting, " +
                "file=MainPages/ViewPage/main_for_selection_actions.kt",
        )
        return
    }
    if (sel != null) caller.pushUserPointedAtSelection(blockId, sel.from, sel.to)
    caller.pushTypedText(blockId, pasted)
    SelectionPopup.hide()
}
