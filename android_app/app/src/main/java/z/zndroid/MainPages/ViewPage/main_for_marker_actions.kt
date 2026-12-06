package z.zndroid.MainPages.ViewPage

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import z.zndroid.components.GlobalPopupManager
import z.zndroid.editor.PageSession
import z.zndroid.editor.copyText
import z.zndroid.editor.selectionSegments
import z.zndroid.markdown_conversion.splitUtf16

//! What the marker menu does once both markers are placed: copy, cut, delete.
//!
//! Direct port of
//! cqrs_state_synchronization/web_interface/src/bbox_drag_reorder_container/main_for_marker_actions.rs.
//!
//! Every one of these edits block text through the same path as any other edit
//! (`PageSession.onInput`: getDiff -> pushEdit -> update the row), so the
//! editors follow the change through the reconcile rule and nothing writes into
//! an editor directly. Removing whole blocks in the middle of the selection goes
//! through `PageSession.deleteBlockById`, the same page edit web's
//! `db::ui_ops::delete_block` performs.
//!
//! The title is never an endpoint (a marker cannot be placed in it) and is never
//! deleted.

/** Copy the selection and leave everything alone. */
fun mainForCopyingSelection(context: Context, session: PageSession) {
    val text = copyText(session.marker1, session.marker2, session.rows)
    if (text == null) {
        GlobalPopupManager.show("Nothing to copy: the two markers are in the same place.")
        return
    }
    writeToClipboard(context, text)
    GlobalPopupManager.show("Selection copied")
}

/** Copy the selection, then remove it. */
fun mainForCuttingSelection(context: Context, session: PageSession) {
    val text = copyText(session.marker1, session.marker2, session.rows)
    if (text == null) {
        GlobalPopupManager.show("Nothing to cut: the two markers are in the same place.")
        return
    }
    writeToClipboard(context, text)
    GlobalPopupManager.show("Selection cut")
    removeSelection(session)
}

/** Remove the selection without touching the clipboard. */
fun mainForDeletingSelection(session: PageSession) {
    removeSelection(session)
}

/**
 * Android's clipboard is synchronous and does not report a refusal the way the
 * browser's async Clipboard API can, so there is no failure branch here. Web
 * waits for the promise and only then shows its popup; the callers above do the
 * same by showing after this returns.
 */
private fun writeToClipboard(context: Context, text: String) {
    val manager = context.getSystemService(ClipboardManager::class.java)
    if (manager == null) {
        android.util.Log.e(
            "MarkerActions",
            "err_msg=no ClipboardManager, so the selection was not written, " +
                "method=writeToClipboard, " +
                "file=MainPages/ViewPage/main_for_marker_actions.kt",
        )
        GlobalPopupManager.showError("Could not copy to the clipboard.")
        return
    }
    manager.setPrimaryClip(ClipData.newPlainText("Selection", text))
}

private fun removeSelection(session: PageSession) {
    val rows = session.rows
    val segments = selectionSegments(session.marker1, session.marker2, rows)
    if (segments == null) {
        GlobalPopupManager.show("Nothing to remove: the two markers are in the same place.")
        return
    }
    val start = segments.first()
    val end = segments.last()
    val startBlockId = start.blockId
    val endBlockId = end.blockId
    val startFrom = start.from
    val endTo = end.to

    val startIndex = rows.indexOfFirst { it.blockId == startBlockId }
    if (startIndex < 0) {
        android.util.Log.e(
            "MarkerActions",
            "err_msg=start block $startBlockId is not in rows, method=removeSelection, " +
                "file=MainPages/ViewPage/main_for_marker_actions.kt",
        )
        return
    }
    val startText = rows[startIndex].textFieldValue.text

    // One block: keep what is on either side of the selection and join it.
    if (startBlockId == endBlockId) {
        val (before, after) = splitUtf16(startText, startFrom, endTo)
        pushTextEdit(session, startBlockId, "$before$after", startFrom)
        clearMarkers(session)
        return
    }

    val endIndex = rows.indexOfFirst { it.blockId == endBlockId }
    if (endIndex < 0) {
        android.util.Log.e(
            "MarkerActions",
            "err_msg=end block $endBlockId is not in rows, method=removeSelection, " +
                "file=MainPages/ViewPage/main_for_marker_actions.kt",
        )
        return
    }
    val endText = rows[endIndex].textFieldValue.text

    // Across blocks: the first block keeps its part before the selection, the
    // last keeps its part after it, and everything strictly between them goes.
    // splitUtf16 agrees on both ends with itself: (from, from).first is the text
    // before `from`, and (to, to).second is the text after `to`.
    val newStart = splitUtf16(startText, startFrom, startFrom).first
    val newEnd = splitUtf16(endText, endTo, endTo).second
    pushTextEdit(session, startBlockId, newStart, startFrom)
    pushTextEdit(session, endBlockId, newEnd, 0)

    // The title is never an endpoint, so it can only be strictly between two
    // markers if a marker sits before it, which cannot happen. Skipping it
    // anyway costs nothing and makes the intent explicit.
    val removable = segments.drop(1).dropLast(1)
        .map { it.blockId }
        .filter { id -> rows.none { it.blockId == id && it.isTitle } }

    for (blockId in removable) {
        session.deleteBlockById(blockId)
    }

    clearMarkers(session)
    z.zndroid.complex_state.page_input_queue.focusAtPos(startBlockId, startFrom)
}

/**
 * The one way block text changes here: the same `PageSession.onInput` any other
 * edit goes through, which diffs, queues the edit and updates the row. The
 * editor follows the row through the reconcile rule.
 *
 * A block at one end of a cross-block selection often comes out of the removal
 * unchanged (deleting to the end of a block leaves the block that starts the
 * span alone). Pushing an identical value would be a letter that says nothing,
 * so that case is skipped, exactly like web's `push_text_edit`.
 */
private fun pushTextEdit(session: PageSession, blockId: String, newText: String, caret: Int) {
    val index = session.rows.indexOfFirst { it.blockId == blockId }
    if (index < 0) {
        android.util.Log.e(
            "MarkerActions",
            "err_msg=no row has block $blockId, so its text was not changed, " +
                "method=pushTextEdit, file=MainPages/ViewPage/main_for_marker_actions.kt",
        )
        return
    }
    val oldText = session.rows[index].textFieldValue.text
    if (oldText == newText) return
    session.onInput(
        index,
        TextFieldValue(newText, selection = TextRange(caret.coerceIn(0, newText.length))),
    )
}

private fun clearMarkers(session: PageSession) {
    session.marker1 = null
    session.marker2 = null
}
