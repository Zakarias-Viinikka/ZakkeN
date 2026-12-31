package z.zndroid.e2e_actions

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import z.zndroid.CommandFailure
import z.zndroid.E2eActionRunner
import z.zndroid.MainPages.ViewPage.mainForCopyingSelection
import z.zndroid.MainPages.ViewPage.mainForCuttingSelection
import z.zndroid.MainPages.ViewPage.mainForDeletingSelection
import z.zndroid.markdown_conversion.Cm
import z.zndroid.editor.PageSession
import z.zndroid.editor.TextMarker
import z.zndroid.editor.hasSelection
import z.zndroid.editor.selectionSegments
import z.zndroid.markdown_conversion.MarkerDecorationCounts

/**
 * Debug-only. The e2e marker commands: place_marker, clear_markers,
 * marker_action, marker_state, marker_decorations, wikilink_labels. They call
 * the same functions the special menu's marker buttons and the marker menu's
 * Copy/Cut/Delete call, so a test drives the app's own entry points rather
 * than a shortcut around them.
 */
object E2eMarkerCommands {

    // ---- place_marker / clear_markers / marker_action --------------------

    /**
     * Place marker 1 or 2 where the caret of [block_id] is. Mirror of the
     * marker buttons in the special menu, which read the caret live through
     * `Cm.getSelection` (see ViewPage.caretForMarker) rather than tracking it.
     */
    suspend fun placeMarker(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        val blockId = args.optString("block_id", "")
        val which = args.optInt("which", 0)
        if (pageId.isEmpty() || blockId.isEmpty()) {
            throw CommandFailure("bad_args", "place_marker needs page_id and block_id")
        }
        if (which != 1 && which != 2) {
            throw CommandFailure("bad_args", "place_marker needs which=1 or which=2")
        }
        val session = E2eActionRunner.requireSession(pageId, E2eActionRunner.SETTLE_TIMEOUT_MS)
        val selection = E2eActionRunner.awaitJs<Pair<Int, Int>>(E2eActionRunner.JS_CALL_TIMEOUT_MS) { cb ->
            Cm.getSelection(blockId) { anchor, head -> cb(anchor to head) }
        } ?: throw CommandFailure("timeout", "block $blockId never answered with its selection")
        val position = minOf(selection.first, selection.second).coerceAtLeast(0)
        withContext(Dispatchers.Main) {
            session.setMarker(which, TextMarker(blockId, position))
        }
        return markerState(session)
    }

    /** Drop both markers. Mirror of the widget's Clear button. */
    suspend fun clearMarkers(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "clear_markers needs page_id")
        val session = E2eActionRunner.requireSession(pageId, E2eActionRunner.SETTLE_TIMEOUT_MS)
        withContext(Dispatchers.Main) { session.clearMarkers() }
        return markerState(session)
    }

    /**
     * Copy, cut, delete or group the span, through the same functions the marker
     * menu's buttons call. `op` is "copy", "cut", "delete" or "group". "group" is
     * the Group button: `PageSession.groupFromMarkers`.
     */
    suspend fun markerAction(context: android.content.Context, args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        val op = args.optString("op", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "marker_action needs page_id")
        val session = E2eActionRunner.requireSession(pageId, E2eActionRunner.SETTLE_TIMEOUT_MS)
        withContext(Dispatchers.Main) {
            when (op) {
                "copy" -> mainForCopyingSelection(context, session)
                "cut" -> mainForCuttingSelection(context, session)
                "delete" -> mainForDeletingSelection(session)
                "group" -> session.groupFromMarkers()
                else -> throw CommandFailure(
                    "bad_args",
                    "op must be copy, cut, delete or group, got '$op'"
                )
            }
        }
        return markerState(session)
    }

    // ---- marker_state ----------------------------------------------------

    /**
     * The marker state the UI derives its drawing from: both markers, whether
     * the span counts as a selection, and the per-block segments in document
     * order. This is what the badges and the highlight are computed from, so a
     * test can assert it the way web's tests assert on the badge elements.
     */
    suspend fun markerStateCommand(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "marker_state needs page_id")
        val session = E2eActionRunner.requireSession(pageId, E2eActionRunner.SETTLE_TIMEOUT_MS)
        return markerState(session)
    }

    private suspend fun markerState(session: PageSession): JSONObject {
        // The markers and the rows are Compose state written on Main, so read
        // them there rather than from this IO coroutine.
        val (marker1, marker2, rows) = withContext(Dispatchers.Main) {
            Triple(session.marker1, session.marker2, session.rows.toList())
        }
        val segments = selectionSegments(marker1, marker2, rows)
        val segmentsJson = JSONArray()
        if (segments != null) {
            for (segment in segments) {
                segmentsJson.put(
                    JSONObject()
                        .put("block_id", segment.blockId)
                        .put("from", segment.from)
                        .put("to", segment.to)
                )
            }
        }
        return JSONObject()
            .put("marker1", markerJson(marker1))
            .put("marker2", markerJson(marker2))
            .put("has_selection", hasSelection(marker1, marker2, rows))
            .put("segments", segmentsJson)
    }

    private fun markerJson(marker: TextMarker?): Any = if (marker == null) {
        JSONObject.NULL
    } else {
        JSONObject().put("block_id", marker.blockId).put("position", marker.position)
    }

    // ---- marker_decorations ----------------------------------------------

    /**
     * How many marker decorations the editor for [block_id] actually drew.
     * Web's tests count `.cm-marker-badge-1` and `.cm-marker-highlight` straight
     * out of the page; this is the same question asked across the bridge, since
     * an Android test has no DOM to look at.
     */
    suspend fun markerDecorations(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "marker_decorations needs block_id")
        E2eActionRunner.awaitEditor(blockId)
        val counts = E2eActionRunner.awaitJs<MarkerDecorationCounts>(E2eActionRunner.JS_CALL_TIMEOUT_MS) { cb ->
            Cm.markerDecorationCounts(blockId, cb)
        } ?: throw CommandFailure("timeout", "block $blockId never answered with its decoration counts")
        return JSONObject()
            .put("badge1", counts.badge1)
            .put("badge2", counts.badge2)
            .put("highlight", counts.highlight)
    }

    // ---- link_to_existing_page -------------------------------------------

    /** Picking a title in "link to existing page": the same function ViewPage calls. */
    suspend fun linkToExistingPage(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        val blockId = args.optString("block_id", "")
        val targetId = args.optString("target_id", "")
        if (pageId.isEmpty() || blockId.isEmpty() || targetId.isEmpty()) {
            throw CommandFailure("bad_args", "link_to_existing_page needs page_id, block_id and target_id")
        }
        val session = E2eActionRunner.requireSession(pageId, E2eActionRunner.SETTLE_TIMEOUT_MS)
        E2eActionRunner.awaitEditor(blockId)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            z.zndroid.MainPages.ViewPage.mainForInsertingALinkToAnExistingPageAtTheCaret(
                session, blockId, targetId,
            )
        }
        return JSONObject()
    }

    // ---- wikilink_labels -------------------------------------------------

    /**
     * The text drawn in each of [blockId]'s `.cm-wikilink` spans, in DOM
     * order. `[[PageNav|id]]` is supposed to draw the linked page's title.
     */
    suspend fun wikilinkLabels(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "wikilink_labels needs block_id")
        E2eActionRunner.awaitEditor(blockId)
        val labels = E2eActionRunner.awaitJs<List<String>>(E2eActionRunner.JS_CALL_TIMEOUT_MS) { cb ->
            Cm.wikilinkLabels(blockId) { cb(it) }
        } ?: throw CommandFailure("timeout", "block $blockId never answered with its wikilink labels")
        return JSONObject().put("labels", JSONArray(labels))
    }
}
