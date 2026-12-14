package z.zndroid.editor

import org.json.JSONObject

/**
 * Pure group structure over a page's rows. No DOM, no Compose state.
 *
 * Direct port of
 * cqrs_state_synchronization/web_interface/src/group_structure.rs.
 *
 * A group is two rows in the page's flat, frac-ordered block list: a group_start
 * and a group_end sharing a group_id. The rows between them are its children.
 * No nesting. The role lives in each row's meta JSON; a row with empty,
 * unreadable or unrecognized meta is a plain text row.
 *
 * An unbalanced group is a logical error and must never happen (a group is
 * created and removed in one letter carrying both rows). These functions must
 * not throw or loop if one shows up: a start with no end is ignored by
 * [groupSpans], an end with no start is ignored the same way.
 */

sealed class RowKind {
    object Text : RowKind()
    data class GroupStart(val groupId: String, val hideGroup: Boolean) : RowKind()
    data class GroupEnd(val groupId: String) : RowKind()
}

data class GroupSpan(
    val groupId: String,
    val startIdx: Int,
    val endIdx: Int,
    val hideGroup: Boolean,
)

private const val GROUP_ROLE = "group_role"
private const val GROUP_ID = "group_id"
private const val HIDE_GROUP = "hide_group"
private const val START = "start"
private const val END = "end"

/** What a row's meta says it is. */
fun kindOf(row: BlockRow): RowKind {
    val value = runCatching { JSONObject(row.meta) }.getOrNull() ?: return RowKind.Text
    val role = value.opt(GROUP_ROLE) as? String ?: return RowKind.Text
    val groupId = value.opt(GROUP_ID) as? String ?: return RowKind.Text
    return when (role) {
        START -> RowKind.GroupStart(
            groupId = groupId,
            hideGroup = value.opt(HIDE_GROUP) as? Boolean ?: false,
        )
        END -> RowKind.GroupEnd(groupId = groupId)
        else -> RowKind.Text
    }
}

fun groupStartMeta(groupId: String, hideGroup: Boolean): String =
    JSONObject()
        .put(GROUP_ROLE, START)
        .put(GROUP_ID, groupId)
        .put(HIDE_GROUP, hideGroup)
        .toString()

fun groupEndMeta(groupId: String): String =
    JSONObject()
        .put(GROUP_ROLE, END)
        .put(GROUP_ID, groupId)
        .toString()

/** Every group on the page, in row order. Unpaired marker rows are left out. */
fun groupSpans(rows: List<BlockRow>): List<GroupSpan> {
    val spans = ArrayList<GroupSpan>()
    // (group_id, start index, hide_group) of every start still looking for its end.
    val open = ArrayList<Triple<String, Int, Boolean>>()

    for ((idx, row) in rows.withIndex()) {
        when (val kind = kindOf(row)) {
            RowKind.Text -> {}
            is RowKind.GroupStart -> open.add(Triple(kind.groupId, idx, kind.hideGroup))
            is RowKind.GroupEnd -> {
                val pos = open.indexOfFirst { it.first == kind.groupId }
                if (pos >= 0) {
                    val (id, startIdx, hide) = open.removeAt(pos)
                    spans.add(GroupSpan(id, startIdx, idx, hide))
                }
            }
        }
    }

    spans.sortBy { it.startIdx }
    return spans
}

/**
 * The group whose area contains [idx]: its group_start row or one of its
 * children. A group_end is the bottom edge, not an area.
 */
fun groupSpanContaining(rows: List<BlockRow>, idx: Int): GroupSpan? =
    groupSpans(rows).firstOrNull { it.startIdx <= idx && idx < it.endIdx }

/**
 * Whether the group is due for removal: it has no children left and its
 * group_start text has been emptied too. A group whose title still holds text
 * stays even with no children; the title goes first, then the group.
 */
fun groupIsEmpty(rows: List<BlockRow>, span: GroupSpan): Boolean {
    val noChildren = ((span.startIdx + 1) until span.endIdx)
        .none { kindOf(rows[it]) is RowKind.Text }
    val titleEmptied = rows.getOrNull(span.startIdx)?.textFieldValue?.text?.isEmpty() ?: false
    return noChildren && titleEmptied
}

/**
 * Whether the caret may sit on this row: never a group_end, and never a child
 * of a collapsed group. The group_start itself is caret-eligible; it holds
 * editable text.
 */
fun isCaretEligible(rows: List<BlockRow>, idx: Int): Boolean {
    val row = rows.getOrNull(idx) ?: return false
    if (kindOf(row) is RowKind.GroupEnd) return false
    return groupSpans(rows).none { it.hideGroup && it.startIdx < idx && idx < it.endIdx }
}

fun caretEligibleRowBelow(rows: List<BlockRow>, idx: Int): Int? {
    for (i in (idx + 1) until rows.size) {
        if (isCaretEligible(rows, i)) return i
    }
    return null
}

fun caretEligibleRowAbove(rows: List<BlockRow>, idx: Int): Int? {
    for (i in (idx - 1) downTo 0) {
        if (isCaretEligible(rows, i)) return i
    }
    return null
}

/**
 * The nearest row above [idx] that holds editable text: a real block or a
 * group_start (its title is editable text). Skips group_end rows and hidden
 * children, so Backspace at the start of a block after a collapsed group lands
 * in that group's title.
 */
fun textRowAbove(rows: List<BlockRow>, idx: Int): Int? {
    for (i in (idx - 1) downTo 0) {
        val kind = kindOf(rows[i])
        val holdsText = kind is RowKind.Text || kind is RowKind.GroupStart
        if (holdsText && isCaretEligible(rows, i)) return i
    }
    return null
}

/**
 * Whether a group over rows [firstIdx]..[lastIdx] would touch an existing
 * group: any row in the range is a group marker, or the range overlaps a group
 * span. A range touching an existing group refuses the group action.
 */
fun rangeTouchesExistingGroup(rows: List<BlockRow>, firstIdx: Int, lastIdx: Int): Boolean {
    val hasMarker = (firstIdx..lastIdx).any { i ->
        rows.getOrNull(i)?.let { kindOf(it) }?.let { it !is RowKind.Text } ?: false
    }
    if (hasMarker) return true
    return groupSpans(rows).any { it.startIdx <= lastIdx && it.endIdx >= firstIdx }
}

/** True when the row at [blockId] is a child of a collapsed group (web's hidden flag). */
fun hiddenInCollapsedGroup(rows: List<BlockRow>, blockId: String): Boolean {
    val idx = rows.indexOfFirst { it.blockId == blockId }
    if (idx < 0) return false
    return groupSpans(rows).any { it.hideGroup && it.startIdx < idx && idx < it.endIdx }
}

/**
 * How one row should be drawn: hidden by a collapsed group (its children and its
 * group_end), indented as a child of a group, and - for a group_start - the
 * label of its toggle button. Same rules as web's `group_flags_per_block` in
 * `drag_reorder_black_box/sync.rs`.
 */
data class GroupRowVisual(
    val hidden: Boolean,
    val inGroup: Boolean,
    val toggleLabel: String?,
)

fun groupRowVisuals(rows: List<BlockRow>): Map<String, GroupRowVisual> {
    val spans = groupSpans(rows)
    val out = LinkedHashMap<String, GroupRowVisual>(rows.size)
    for ((i, row) in rows.withIndex()) {
        var hidden = false
        var inGroup = false
        for (span in spans) {
            if (span.startIdx < i && i <= span.endIdx && span.hideGroup) hidden = true
            if (span.startIdx < i && i < span.endIdx) inGroup = true
        }
        if (row.isTitle) hidden = false
        val kind = kindOf(row)
        val label = if (kind is RowKind.GroupStart) {
            if (kind.hideGroup) "show" else "hide"
        } else {
            null
        }
        out[row.blockId] = GroupRowVisual(hidden = hidden, inGroup = inGroup, toggleLabel = label)
    }
    return out
}

/** Defensive check: every marker row pairs up. Only tests and sanity checks need this. */
fun groupsAreBalanced(rows: List<BlockRow>): Boolean {
    val markerRows = rows.count { kindOf(it) !is RowKind.Text }
    return groupSpans(rows).size * 2 == markerRows
}
