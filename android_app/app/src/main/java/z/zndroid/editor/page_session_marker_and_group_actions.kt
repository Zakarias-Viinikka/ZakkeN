package z.zndroid.editor

import rustlib.my_yrs_lib.PositionToInsert
import java.util.UUID

// Marker placement and the group actions of PageSession.

/** Put [marker] in slot 1 or 2. Web's `place_marker` callbacks do the same write. */
fun PageSession.applySetMarker(which: Int, marker: TextMarker) {
    if (which == 1) marker1 = marker else marker2 = marker
}

/** Drop both markers. Web's `clear_markers` callback. */
fun PageSession.applyClearMarkers() {
    marker1 = null
    marker2 = null
}

/**
 * Remove the two rows of every group that is due for removal: no children
 * left AND its group_start text emptied. Mirror of web's
 * `main_for_removing_emptied_group`. Runs right after an op that could have
 * emptied one (delete, merge, drag out), on the device where the user acted.
 */
fun PageSession.applyRemoveEmptiedGroups() {
    val emptied = groupSpans(rows)
        .filter { groupIsEmpty(rows, it) }
        .map { rows[it.startIdx].blockId to rows[it.endIdx].blockId }
    for ((startId, endId) in emptied) {
        batcher.pushGroupRemove(startId, endId)
        val startIdx = rows.indexOfFirst { it.blockId == startId }
        val endIdx = rows.indexOfFirst { it.blockId == endId }
        // Remove the later index first so the earlier one does not shift.
        if (endIdx >= 0) rows.removeAt(endIdx)
        if (startIdx >= 0) rows.removeAt(startIdx)
    }
}

/**
 * Flip the hidden state of the group whose start row is [startBlockId].
 * Mirror of web's `main_for_toggling_group_hidden`: writes the whole new
 * meta string through edit_block_meta (last-writer-wins).
 */
fun PageSession.applyToggleGroupHidden(startBlockId: String) {
    val idx = rows.indexOfFirst { it.blockId == startBlockId }
    if (idx < 0) {
        android.util.Log.e(
            "PageSession",
            "err_msg=no row has block $startBlockId, so the group was not toggled, " +
                "method=toggleGroupHidden, file=editor/page_session_marker_and_group_actions.kt",
        )
        return
    }
    val kind = kindOf(rows[idx])
    if (kind !is RowKind.GroupStart) {
        android.util.Log.e(
            "PageSession",
            "err_msg=block $startBlockId is not a group_start, so the group was not " +
                "toggled, method=toggleGroupHidden, file=editor/page_session_marker_and_group_actions.kt",
        )
        return
    }
    val newMeta = groupStartMeta(kind.groupId, !kind.hideGroup)
    batcher.pushMeta(startBlockId, newMeta)
    rows[idx].meta = newMeta
}

/**
 * Create a group from the two markers. Mirror of web's
 * `main_for_grouping_the_marker_selection`, with the same popups.
 */
fun PageSession.applyGroupFromMarkers() {
    val segments = selectionSegments(marker1, marker2, rows)
    if (segments == null) {
        z.zndroid.components.GlobalPopupManager.show("Place both markers first.")
        return
    }
    val rangeIndices = segments
        .mapNotNull { seg -> rows.indexOfFirst { it.blockId == seg.blockId }.takeIf { it >= 0 } }
        .filter { !rows[it].isTitle }
    if (rangeIndices.isEmpty()) {
        z.zndroid.components.GlobalPopupManager.show("Nothing to group.")
        return
    }
    val firstIdx = rangeIndices.first()
    val lastIdx = rangeIndices.last()
    if (rangeTouchesExistingGroup(rows, firstIdx, lastIdx)) {
        z.zndroid.components.GlobalPopupManager.show(
            "Cannot group: the range touches an existing group."
        )
        return
    }
    val startId = UUID.randomUUID().toString().replace("-", "")
    val endId = UUID.randomUUID().toString().replace("-", "")
    val startMeta = groupStartMeta(startId, false)
    val endMeta = groupEndMeta(startId)
    val startPosition = PositionToInsert.Between(
        rows.getOrNull(firstIdx - 1)?.blockId,
        rows[firstIdx].blockId,
    )
    val endPosition = PositionToInsert.Between(
        rows[lastIdx].blockId,
        rows.getOrNull(lastIdx + 1)?.blockId,
    )
    batcher.pushGroupCreate(startId, endId, startPosition, endPosition, startMeta, endMeta)
    rows.add(lastIdx + 1, BlockRow(endId, false, "", endMeta))
    rows.add(firstIdx, BlockRow(startId, false, "", startMeta))
    marker1 = null
    marker2 = null
}

/**
 * Remove the group whose span contains the block the caret is in. Mirror of
 * web's `main_for_deleting_the_group_at_caret`.
 */
fun PageSession.applyDeleteGroupAtCaret(blockId: String) {
    val idx = rows.indexOfFirst { it.blockId == blockId }
    if (idx < 0) {
        z.zndroid.components.GlobalPopupManager.show("Click into a block first.")
        return
    }
    val span = groupSpanContaining(rows, idx)
    if (span == null) {
        z.zndroid.components.GlobalPopupManager.show("The caret is not inside a group.")
        return
    }
    val startId = rows[span.startIdx].blockId
    val endId = rows[span.endIdx].blockId
    batcher.pushGroupRemove(startId, endId)
    rows.removeAt(span.endIdx)
    rows.removeAt(span.startIdx)
}
