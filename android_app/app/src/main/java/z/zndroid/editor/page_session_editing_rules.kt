package z.zndroid.editor

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import rustlib.my_yrs_lib.PositionToInsert
import rustlib.text_diff.getDiff
import z.zndroid.complex_state.page_input_queue.focusAtEnd
import z.zndroid.complex_state.page_input_queue.focusAtPos
import z.zndroid.complex_state.page_input_queue.focusAtStart
import z.zndroid.complex_state.page_input_queue.focusStay
import java.util.UUID

// The editing rules of PageSession: what a key, a delete, a move or an arrow
// does to the rows and the batcher.

fun PageSession.applyInput(rowIndex: Int, newValue: TextFieldValue) {
    val row = rows[rowIndex]
    val old = row.textFieldValue
    if (newValue.text == old.text) {
        row.textFieldValue = newValue
        return
    }
    // A marker is glued to its spot in the text, so it has to move before
    // anyone downstream reads the new text and the old marker. Web does the
    // same thing in its container's on_input wrapper, before the app sees
    // the event.
    val shifted = shiftMarkersForBlock(marker1, marker2, row.blockId, old.text, newValue.text)
    if (shifted.first != marker1) marker1 = shifted.first
    if (shifted.second != marker2) marker2 = shifted.second
    val diff = getDiff(old.text, newValue.text)
    batcher.pushEdit(row.blockId, diff)
    row.textFieldValue = newValue
}

fun PageSession.applyEnter(rowIndex: Int, cursorPos: Int) {
    val row = rows[rowIndex]
    val text = row.textFieldValue.text
    val cursor = cursorPos.coerceIn(0, text.length)
    android.util.Log.i(
        "E2EChanges",
        "onEnter block=${row.blockId} shadow=\"$text\" cmCursor=$cursorPos " +
            "usedCursor=$cursor"
    )
    val head = text.substring(0, cursor)
    val tail = text.substring(cursor)

    if (head != text) {
        batcher.pushEdit(row.blockId, getDiff(text, head))
    }

    val newId = UUID.randomUUID().toString().replace("-", "")
    val above = row.blockId
    val below = rows.getOrNull(rowIndex + 1)?.blockId
    batcher.pushAdd(newId, tail, PositionToInsert.Between(above, below))

    val newRow = BlockRow(newId, false, tail)
    rows.add(rowIndex + 1, newRow)
    row.textFieldValue = row.textFieldValue.copy(
        text = head,
        selection = TextRange(head.length)
    )
    lastCaretRequest = focusAtStart(newId)
}

/**
 * Handles input containing one or more newlines (soft-keyboard Enter or
 * multi-line paste). Splits normalized lines into the current block plus
 * newly inserted blocks below it, preserving text before/after the paste
 * and placing focus at the exact cursor location in the target block.
 */
fun PageSession.applyMultiLineInput(rowIndex: Int, newValue: TextFieldValue) {
    val row = rows[rowIndex]
    val oldText = row.textFieldValue.text
    val rawText = newValue.text
    val normalized = rawText.replace("\r\n", "\n").replace('\r', '\n')
    val parts = normalized.split('\n')
    if (parts.size <= 1) {
        onInput(rowIndex, newValue.copy(text = normalized))
        return
    }

    val rawCursor = newValue.selection.start.coerceIn(0, rawText.length)
    val normalizedCursor = rawText.substring(0, rawCursor)
        .replace("\r\n", "\n")
        .replace('\r', '\n')
        .length

    var remaining = normalizedCursor
    var targetPartIdx = parts.lastIndex
    var targetOffset = parts.last().length
    for (i in parts.indices) {
        val lineLen = parts[i].length
        if (remaining <= lineLen) {
            targetPartIdx = i
            targetOffset = remaining
            break
        }
        remaining -= lineLen + 1
    }

    val firstText = parts[0]
    if (firstText != oldText) {
        batcher.pushEdit(row.blockId, getDiff(oldText, firstText))
    }
    row.textFieldValue = row.textFieldValue.copy(
        text = firstText,
        selection = TextRange(firstText.length)
    )

    val originalBelow = rows.getOrNull(rowIndex + 1)?.blockId
    var prevId = row.blockId
    val insertedRows = ArrayList<BlockRow>(parts.size - 1)
    for (i in 1 until parts.size) {
        val newId = UUID.randomUUID().toString().replace("-", "")
        val partText = parts[i]
        batcher.pushAdd(newId, partText, PositionToInsert.Between(prevId, originalBelow))
        val newRow = BlockRow(newId, false, partText)
        rows.add(rowIndex + i, newRow)
        insertedRows.add(newRow)
        prevId = newId
    }

    val targetRow = if (targetPartIdx == 0) row else insertedRows[targetPartIdx - 1]
    if (targetPartIdx == 0) {
        targetRow.textFieldValue = targetRow.textFieldValue.copy(
            selection = TextRange(targetOffset)
        )
    }
    lastCaretRequest = focusAtPos(targetRow.blockId, targetOffset)
}

fun PageSession.applyBackspaceAtStart(rowIndex: Int) {
    // Every return path must answer the in-flight item with exactly one caret
    // destination, or the executor waits out STRUCTURAL_DESTINATION_TIMEOUT_MS
    // (a one-second input freeze). Mirrors web's on_merge_with_above.rs and
    // on_delete_request.rs.
    //
    // Web sends MergeUp on an empty block to on_delete_request and on a
    // non-empty block to on_merge_with_above; both live here. Group trips
    // copied from web:
    //  - a group marker row is never merged or deleted here;
    //  - the "at least one body block" guard counts only Text rows;
    //  - the row above is textRowAbove (a group title is editable text,
    //    a group_end and hidden children are skipped);
    //  - after a delete or merge, an emptied group is removed.
    val row = rows[rowIndex]
    if (row.isTitle) {
        focusStay()
        return
    }
    val kind = kindOf(row)
    if (kind is RowKind.GroupStart || kind is RowKind.GroupEnd) {
        focusStay()
        return
    }
    if (row.textFieldValue.text.isEmpty()) {
        // web's on_delete_request.
        val normalCount = rows.count { !it.isTitle && kindOf(it) is RowKind.Text }
        if (normalCount <= 1) {
            focusStay()
            return
        }
        val aboveId = caretEligibleRowAbove(rows, rowIndex)?.let { rows[it].blockId }
        batcher.pushDelete(row.blockId)
        rows.removeAt(rowIndex)
        removeEmptiedGroups()
        if (aboveId != null) {
            focusAtEnd(aboveId)
        } else {
            focusStay()
        }
        return
    }
    // Non-empty: web's on_merge_with_above.
    val aboveIndex = textRowAbove(rows, rowIndex)
    if (aboveIndex == null) {
        focusStay()
        return
    }
    val above = rows[aboveIndex]
    if (above.isTitle) {
        // The title is not an ordinary block; it never absorbs a merge.
        focusStay()
        return
    }
    if (above.textFieldValue.text.isEmpty()) {
        batcher.pushDelete(above.blockId)
        rows.removeAt(aboveIndex)
        removeEmptiedGroups()
        focusAtStart(row.blockId)
        return
    }
    val aboveOld = above.textFieldValue.text
    val joinOffset = aboveOld.length
    val combined = aboveOld + row.textFieldValue.text
    // Push the appending edit BEFORE mutating the row's shadow text.
    // If we compute the diff after the mutation the diff is NoDiff
    // and the merged text never reaches the boss. Later edits then
    // overrun the shorter boss text and yrs throws "couldn't remove
    // N items from an array". This is the 2026-11-25 device bug
    // called "save failed couldn't remove 3 items from an array".
    batcher.pushEdit(above.blockId, getDiff(aboveOld, combined))
    above.textFieldValue = above.textFieldValue.copy(
        text = combined,
        selection = TextRange(joinOffset)
    )
    batcher.pushDelete(row.blockId)
    rows.removeAt(rowIndex)
    removeEmptiedGroups()
    focusAtPos(above.blockId, joinOffset)
}

fun PageSession.applyDeleteBlock(rowIndex: Int) {
    if (rowIndex <= 0) return
    val row = rows[rowIndex]
    if (row.isTitle) return
    // web's on_delete_request: a group marker is not a normal block, and
    // the guard counts only Text rows.
    if (kindOf(row) !is RowKind.Text) return
    val normalCount = rows.count { !it.isTitle && kindOf(it) is RowKind.Text }
    if (normalCount <= 1) return
    // web's on_delete_request: the caret goes to the nearest caret-eligible
    // row above, skipping group_end rows and hidden children.
    val aboveId = caretEligibleRowAbove(rows, rowIndex)?.let { rows[it].blockId }
    deleteBlockById(row.blockId)
    removeEmptiedGroups()
    if (aboveId != null) {
        focusAtEnd(aboveId)
    } else {
        focusStay()
    }
}

/**
 * The page edit half of deleting a block: queue the delete and drop the row.
 * Nothing about the caret, no guard.
 *
 * Mirror of web's `db::ui_ops::delete_block`, which is also just the page
 * edit; web's callers decide the rest. `onDeleteBlock` is the user action
 * and keeps its guard and caret request on top of this.
 *
 * Returns false when no row has that id, so a caller working from stale ids
 * can tell.
 */
fun PageSession.applyDeleteBlockById(blockId: String): Boolean {
    val index = rows.indexOfFirst { it.blockId == blockId }
    if (index < 0) {
        android.util.Log.e(
            "PageSession",
            "err_msg=no row has block $blockId, so nothing was deleted, " +
                "method=deleteBlockById, file=editor/page_session_editing_rules.kt",
        )
        return false
    }
    batcher.pushDelete(blockId)
    rows.removeAt(index)
    return true
}

fun PageSession.applyMoveUp(rowIndex: Int) {
    if (rowIndex < 2) return
    val moved = rows[rowIndex]
    if (moved.isTitle) return
    val above1 = rows[rowIndex - 1]
    val above2 = rows[rowIndex - 2]
    batcher.pushMove(moved.blockId, above2.blockId, above1.blockId)
    rows.removeAt(rowIndex)
    rows.add(rowIndex - 1, moved)
}

fun PageSession.applyMoveDown(rowIndex: Int) {
    if (rowIndex >= rows.size - 1) return
    val moved = rows[rowIndex]
    if (moved.isTitle) return
    val below1 = rows[rowIndex + 1]
    val below2 = rows.getOrNull(rowIndex + 2)
    batcher.pushMove(moved.blockId, below1.blockId, below2?.blockId)
    rows.removeAt(rowIndex)
    rows.add(rowIndex + 1, moved)
}

/**
 * Move [blockId] so it lands directly before [beforeId] — or at the end of
 * the page when [beforeId] is null. This is the drag bubble's drop: Android
 * reorders blocks within the page and nowhere else, and the bubble drag is
 * the only way a block moves at all.
 *
 * The title is never a candidate: index 0 stays, and nothing lands there.
 * A drop that would leave the order unchanged does nothing — no queued move,
 * no row mutation. The move is pushed with the neighbours of the FINAL
 * order, which is what the years move op expects.
 *
 * Returns false when the drop was refused (stale ids, or the title), after
 * logging it; the caller has nothing to undo on that path.
 */
fun PageSession.applyMoveBlockTo(blockId: String, beforeId: String?): Boolean {
    val from = rows.indexOfFirst { it.blockId == blockId }
    if (from < 0) {
        android.util.Log.e(
            "PageSession",
            "err_msg=no row has block $blockId, so nothing was moved, " +
                "method=onMoveBlockTo, file=editor/page_session_editing_rules.kt",
        )
        return false
    }
    val moved = rows[from]
    if (moved.isTitle) {
        android.util.Log.e(
            "PageSession",
            "err_msg=block $blockId is the title, so nothing was moved, " +
                "method=onMoveBlockTo, file=editor/page_session_editing_rules.kt",
        )
        return false
    }
    // A group marker row is not draggable (web: apply_move refuses
    // is_title || group_row; a group_start is dragged as a whole group,
    // which Android does not have).
    val movedKind = kindOf(moved)
    if (movedKind is RowKind.GroupEnd || movedKind is RowKind.GroupStart) {
        android.util.Log.e(
            "PageSession",
            "err_msg=block $blockId is a group marker row, so nothing was moved, " +
                "method=onMoveBlockTo, file=editor/page_session_editing_rules.kt",
        )
        return false
    }
    if (beforeId == blockId) return true
    if (beforeId != null && rows.none { it.blockId == beforeId }) {
        android.util.Log.e(
            "PageSession",
            "err_msg=no row has block $beforeId, which is what block " +
                "$blockId was dropped before, so nothing was moved, " +
                "method=onMoveBlockTo, file=editor/page_session_editing_rules.kt",
        )
        return false
    }
    // A group_end is never a drop target (web's apply_move: a group_row
    // neither moves nor receives a drop).
    if (beforeId != null) {
        val beforeRow = rows.first { it.blockId == beforeId }
        if (kindOf(beforeRow) is RowKind.GroupEnd) {
            android.util.Log.e(
                "PageSession",
                "err_msg=block $beforeId is a group_end row, so block " +
                    "$blockId was not dropped before it, " +
                    "method=onMoveBlockTo, file=editor/page_session_editing_rules.kt",
            )
            return false
        }
    }
    // Take the moving row out first, then read `beforeId`'s slot in what is
    // left: that is the index it has to be inserted at. Never index 0.
    val without = rows.filterIndexed { i, _ -> i != from }
    val insertAt = if (beforeId == null) {
        without.size
    } else {
        without.indexOfFirst { it.blockId == beforeId }.coerceAtLeast(1)
    }
    if (insertAt == from) return true
    val above = without[insertAt - 1]
    val below = without.getOrNull(insertAt)
    batcher.pushMove(moved.blockId, above.blockId, below?.blockId)
    rows.removeAt(from)
    rows.add(insertAt, moved)
    // A drag can take the last child out of a group (web: on_move.rs calls
    // remove_emptied_group_on_from_page after reordering the rows).
    removeEmptiedGroups()
    return true
}

fun PageSession.applyArrow(rowIndex: Int, goDown: Boolean): Boolean {
    // web's on_navigate: the neighbouring CARET-ELIGIBLE row. A group_end and
    // the children of a collapsed group are skipped. Every return path must
    // answer the in-flight item with exactly one caret destination.
    val target = if (goDown) {
        caretEligibleRowBelow(rows, rowIndex)
    } else {
        caretEligibleRowAbove(rows, rowIndex)
    }
    if (target == null) {
        focusStay()
        return false
    }
    if (goDown) {
        focusAtStart(rows[target].blockId)
    } else {
        focusAtEnd(rows[target].blockId)
    }
    return true
}
