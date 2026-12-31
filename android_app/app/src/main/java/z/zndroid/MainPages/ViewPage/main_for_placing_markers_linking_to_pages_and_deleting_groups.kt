package z.zndroid.MainPages.ViewPage

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import z.zndroid.components.GlobalPopupManager
import z.zndroid.complex_state.page_input_queue.focusAtPos
import z.zndroid.complex_state.page_input_queue.getEditorHandle
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle
import z.zndroid.editor.PageSession
import z.zndroid.editor.RowKind
import z.zndroid.editor.TextMarker
import z.zndroid.editor.kindOf
import z.zndroid.markdown_conversion.Cm

//! What the special menu and the bubble's page actions do to the open page:
//! place a marker, insert a wikilink at the caret, delete the group at the
//! caret. Outside `ViewPage.kt` so the page composable only wires state.

/**
 * Put marker [which] (1 or 2) at the caret of the block the user last focused.
 * Returns where the marker landed (block id, position) so the caller can put
 * the caret back there; null when nothing was placed (no block, a group title,
 * or the editor never answered its selection), after showing the popup or
 * logging the reason.
 */
suspend fun mainForPlacingAMarkerAtTheCaretInTheFocusedBlock(
    which: Int,
    currentSession: PageSession,
    focusedBlockId: String?,
): Pair<String, Int>? {
    val at = caretForMarker(currentSession, focusedBlockId) ?: return null
    currentSession.setMarker(which, TextMarker(at.first, at.second))
    return at
}

/**
 * Where a marker goes: the block the user last pointed at, and the caret
 * position read out of that editor when the button is pressed.
 *
 * Web copies its `last_edit` (block id + last reported caret) because its
 * menu's text field takes focus and its editors only report while focused.
 * Android has no `last_edit`: the caret is read live through the bridge,
 * which is the same read [mainForInsertingAWikilinkAtTheCaret] makes. A
 * CodeMirror keeps its selection across a blur, so the position is still
 * valid after the menu opens. The block half reuses ViewPage's existing
 * `focusedBlockId`, the same signal link insertion uses.
 *
 * Returns null after showing a popup (and logging where it is a failure).
 */
suspend fun caretForMarker(
    currentSession: PageSession?,
    focusedBlockId: String?,
): Pair<String, Int>? {
    val blockId = focusedBlockId
    if (blockId == null) {
        GlobalPopupManager.show("Click into a block first, then place the marker.")
        return null
    }
    // web's marker_target: a marker cannot be placed in a group title.
    val markerRow = currentSession?.rows?.firstOrNull { it.blockId == blockId }
    if (markerRow != null && kindOf(markerRow) is RowKind.GroupStart) {
        GlobalPopupManager.show("A marker cannot be placed in a group title.")
        return null
    }
    val selection = Cm.getSelection(blockId)
    if (selection == null) {
        android.util.Log.e(
            "ViewPage",
            "err_msg=block $blockId never answered with its selection, so a marker was " +
                "not placed, method=caretForMarker, " +
                "file=MainPages/ViewPage/main_for_placing_markers_linking_to_pages_and_deleting_groups.kt",
        )
        GlobalPopupManager.show("Could not read the caret, so the marker was not placed.")
        return null
    }
    val (anchor, head) = selection
    return blockId to minOf(anchor, head).coerceAtLeast(0)
}

/**
 * Insert [linkText] at the caret of [blockId], written the way web's
 * main_for_inserting_link_to_existing_page.rs writes it: compute the new text,
 * push the edit, update the block, then ask for the caret. Nothing writes into
 * the editor directly — the reconcile rule carries the new text in, and the
 * queue places the caret.
 */
suspend fun mainForInsertingAWikilinkAtTheCaret(
    currentSession: PageSession,
    blockId: String,
    linkText: String,
) {
    val handle = getEditorHandle(blockId)
    val caller = plexgetPageInputQueueCallerHandle()
    if (handle == null || caller == null) {
        android.util.Log.e(
            "ViewPage",
            "err_msg=block $blockId has no editor handle, so the link was not inserted, " +
                "method=insertWikilinkAtCursor, " +
                "file=MainPages/ViewPage/main_for_placing_markers_linking_to_pages_and_deleting_groups.kt",
        )
        return
    }
    val currentText = handle.currentText()
    if (currentText == null) {
        android.util.Log.e(
            "ViewPage",
            "err_msg=block $blockId never answered with its text, so the link was not " +
                "inserted, method=insertWikilinkAtCursor, " +
                "file=MainPages/ViewPage/main_for_placing_markers_linking_to_pages_and_deleting_groups.kt",
        )
        return
    }
    val selection = handle.selection()
    if (selection == null) {
        android.util.Log.e(
            "ViewPage",
            "err_msg=block $blockId never answered with its selection, so the link was not " +
                "inserted, method=insertWikilinkAtCursor, " +
                "file=MainPages/ViewPage/main_for_placing_markers_linking_to_pages_and_deleting_groups.kt",
        )
        return
    }
    val (anchor, head) = selection
    val lo = minOf(anchor, head).coerceIn(0, currentText.length)
    val hi = maxOf(anchor, head).coerceIn(0, currentText.length)
    val newText = currentText.substring(0, lo) + linkText + currentText.substring(hi)
    val caret = lo + linkText.length

    val idx = currentSession.rows.indexOfFirst { it.blockId == blockId }
    if (idx < 0) {
        android.util.Log.e(
            "ViewPage",
            "err_msg=block $blockId is not in the session, so the link was not inserted, " +
                "method=insertWikilinkAtCursor, " +
                "file=MainPages/ViewPage/main_for_placing_markers_linking_to_pages_and_deleting_groups.kt",
        )
        return
    }
    currentSession.onInput(idx, TextFieldValue(newText, selection = TextRange(caret)))
    caller.pushReconcileBlockWithContent(blockId, 0)
    focusAtPos(blockId, caret)
}

/**
 * Delete the group whose span contains the caret, in the focused block or the
 * first body block when nothing is focused. The special menu's "delete group"
 * row and the bubble's DeleteGroup both land here.
 */
fun mainForDeletingTheGroupAtTheCaret(currentSession: PageSession?, focusedBlockId: String?) {
    val target = focusedBlockId ?: currentSession?.rows?.firstOrNull { !it.isTitle }?.blockId
    if (currentSession != null && target != null) {
        currentSession.deleteGroupAtCaret(target)
    } else {
        GlobalPopupManager.show("Click into a block first.")
    }
}

/** The special menu's "link to existing page": a link to [pageId] at the caret of [blockId]. */
suspend fun mainForInsertingALinkToAnExistingPageAtTheCaret(
    currentSession: PageSession,
    blockId: String,
    pageId: String,
) {
    mainForInsertingAWikilinkAtTheCaret(currentSession, blockId, "[[PageNav|$pageId]]")
}
