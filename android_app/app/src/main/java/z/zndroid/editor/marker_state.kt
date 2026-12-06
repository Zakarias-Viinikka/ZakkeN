package z.zndroid.editor

import z.zndroid.markdown_conversion.MarkerOverlay

//! The two text markers, and the selection derived from them.
//!
//! Direct port of
//! cqrs_state_synchronization/web_interface/src/bbox_drag_reorder_container/marker_state.rs.
//!
//! A marker is a position, not a selection. Marker 1 and marker 2 are
//! independent of each other and either can be placed or moved without the
//! other; the selection is whatever lies between them in document order. That
//! is what lets a span cross blocks: every block is its own CodeMirror with its
//! own document, and a CodeMirror selection does not reach outside one document.
//!
//! Positions are UTF-16 code units, the same unit the editor, `CaretPlace.At`
//! and the queue's caret destinations use. Kotlin strings are UTF-16 already,
//! so a String index is a UTF-16 offset and `substring` is the slice; there is
//! no encode step like the Rust side needs.
//!
//! Web keeps the two markers in `RwSignal`s inside its container because that
//! container owns `last_edit`. On Android the owner is ViewPage, which holds
//! them as Compose state; these functions take the current values.

/** One marker: which block it is in, and where in that block's text. */
data class TextMarker(
    val blockId: String,
    val position: Int,
)

/** A piece of the selection that lies inside one block. */
data class SelectionSegment(
    val blockId: String,
    val from: Int,
    val to: Int,
)

/**
 * The whole selection, block by block, in document order. Null when there are
 * not two markers, when either marker's block is gone, or when both markers sit
 * in the same place (that is a marker, not a selection).
 */
fun selectionSegments(
    marker1: TextMarker?,
    marker2: TextMarker?,
    rows: List<BlockRow>,
): List<SelectionSegment>? {
    val m1 = marker1 ?: return null
    val m2 = marker2 ?: return null

    val idx1 = rows.indexOfFirst { it.blockId == m1.blockId }
    val idx2 = rows.indexOfFirst { it.blockId == m2.blockId }
    if (idx1 < 0 || idx2 < 0) return null

    val first: Int
    val second: Int
    val start: TextMarker
    val end: TextMarker
    if (idx1 < idx2 || (idx1 == idx2 && m1.position <= m2.position)) {
        first = idx1
        second = idx2
        start = m1
        end = m2
    } else {
        first = idx2
        second = idx1
        start = m2
        end = m1
    }

    if (start.blockId == end.blockId && start.position == end.position) return null

    val segments = ArrayList<SelectionSegment>(second - first + 1)
    if (first == second) {
        val len = rows[first].textFieldValue.text.length
        val from = start.position.coerceIn(0, len)
        val to = end.position.coerceIn(from, len)
        segments.add(SelectionSegment(start.blockId, from, to))
    } else {
        for (index in first..second) {
            val block = rows[index]
            val len = block.textFieldValue.text.length
            val from = if (block.blockId == start.blockId) start.position.coerceIn(0, len) else 0
            val to = if (block.blockId == end.blockId) end.position.coerceIn(0, len) else len
            segments.add(SelectionSegment(block.blockId, from, to))
        }
    }
    return segments
}

/**
 * True when both markers exist and at least one piece of the span is
 * non-empty.
 *
 * Two markers that both sit at a block edge give segments that are all
 * zero-length. That is not a selection: there is nothing to copy, cut or
 * delete, and counting it as one is how a delete empties two whole blocks for
 * no reason.
 */
fun hasSelection(
    marker1: TextMarker?,
    marker2: TextMarker?,
    rows: List<BlockRow>,
): Boolean {
    val segments = selectionSegments(marker1, marker2, rows) ?: return false
    return segments.any { it.from < it.to }
}

/**
 * The selection as one string, block by block joined with newlines. Null when
 * there is no selection. An empty piece at either edge is dropped, so selecting
 * from the end of one block to the start of a later one does not produce a
 * leading or trailing newline.
 */
fun copyText(
    marker1: TextMarker?,
    marker2: TextMarker?,
    rows: List<BlockRow>,
): String? {
    val segments = selectionSegments(marker1, marker2, rows) ?: return null
    val pieces = ArrayList<String>(segments.size)
    for ((index, segment) in segments.withIndex()) {
        val text = rows.firstOrNull { it.blockId == segment.blockId }?.textFieldValue?.text ?: ""
        val piece = text.substring(
            segment.from.coerceIn(0, text.length),
            segment.to.coerceIn(segment.from.coerceIn(0, text.length), text.length),
        )
        val isEdge = index == 0 || index == segments.lastIndex
        if (isEdge && piece.isEmpty()) continue
        pieces.add(piece)
    }
    val joined = pieces.joinToString("\n")
    return joined.ifEmpty { null }
}

/**
 * Badges to draw in one block: (which marker, UTF-16 position), sorted by
 * position so two markers at the same spot draw in a fixed order.
 */
fun badgesInBlock(
    marker1: TextMarker?,
    marker2: TextMarker?,
    blockId: String,
): List<Pair<String, Int>> {
    val out = ArrayList<Pair<String, Int>>(2)
    if (marker1 != null && marker1.blockId == blockId) out.add("1" to marker1.position)
    if (marker2 != null && marker2.blockId == blockId) out.add("2" to marker2.position)
    out.sortWith(compareBy({ it.second }, { it.first }))
    return out
}

fun highlightInBlock(
    marker1: TextMarker?,
    marker2: TextMarker?,
    rows: List<BlockRow>,
    blockId: String,
): Pair<Int, Int>? {
    val segments = selectionSegments(marker1, marker2, rows) ?: return null
    val segment = segments.firstOrNull { it.blockId == blockId } ?: return null
    return if (segment.from < segment.to) segment.from to segment.to else null
}

/** What one block's editor should draw: its own badges, and its part of the selection. */
fun overlayForBlock(
    marker1: TextMarker?,
    marker2: TextMarker?,
    rows: List<BlockRow>,
    blockId: String,
): MarkerOverlay = MarkerOverlay(
    badges = badgesInBlock(marker1, marker2, blockId),
    highlight = highlightInBlock(marker1, marker2, rows, blockId),
)

/**
 * Where a marker ends up after its block's text changed.
 *
 * Same approach as web's `shift_marker_on_edit`: find the common prefix and the
 * common suffix of the two texts, and decide by which side of the change the
 * marker was on. A marker left of the change stays put, one right of it moves
 * with the length delta, and one inside the changed region collapses to the
 * start of the change.
 */
fun shiftMarkerOnEdit(oldIdx: Int, oldText: String, newText: String): Int {
    if (oldText == newText) return oldIdx.coerceIn(0, newText.length)

    var prefix = 0
    while (prefix < oldText.length && prefix < newText.length &&
        oldText[prefix] == newText[prefix]
    ) {
        prefix++
    }

    var suffix = 0
    while (suffix < oldText.length - prefix && suffix < newText.length - prefix &&
        oldText[oldText.length - 1 - suffix] == newText[newText.length - 1 - suffix]
    ) {
        suffix++
    }

    val result = when {
        oldIdx <= prefix -> oldIdx
        oldIdx >= oldText.length - suffix -> oldIdx + (newText.length - oldText.length)
        else -> prefix
    }
    return result.coerceIn(0, newText.length)
}

/**
 * Keep both markers glued to their spot in a block whose text the user just
 * changed. A marker in another block is untouched: that text did not change.
 *
 * Web runs this from its container's `on_input` wrapper, before the app sees the
 * event. On Android the equivalent seam is `PageSession.onInput`, which is the
 * one place a user edit lands with both the old and the new text in hand.
 */
fun shiftMarkersForBlock(
    marker1: TextMarker?,
    marker2: TextMarker?,
    blockId: String,
    oldText: String,
    newText: String,
): Pair<TextMarker?, TextMarker?> {
    fun shiftOne(marker: TextMarker?): TextMarker? {
        if (marker == null || marker.blockId != blockId) return marker
        return TextMarker(marker.blockId, shiftMarkerOnEdit(marker.position, oldText, newText))
    }
    return shiftOne(marker1) to shiftOne(marker2)
}
