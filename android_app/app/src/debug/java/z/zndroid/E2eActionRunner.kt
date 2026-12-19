package z.zndroid

import android.os.SystemClock
import android.util.Log
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.platform.AndroidUiDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import z.zndroid.MainPages.ViewPage.mainForCopyingSelection
import z.zndroid.MainPages.ViewPage.mainForCuttingSelection
import z.zndroid.MainPages.ViewPage.mainForDeletingSelection
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.editor.E2eEditorRegistry
import z.zndroid.editor.OpenPageRegistry
import z.zndroid.editor.PageSession
import z.zndroid.editor.RowKind
import z.zndroid.editor.TextMarker
import z.zndroid.editor.groupRowVisuals
import z.zndroid.editor.groupSpans
import z.zndroid.editor.hasSelection
import z.zndroid.editor.kindOf
import z.zndroid.editor.selectionSegments
import z.zndroid.markdown_conversion.Cm
import z.zndroid.markdown_conversion.MarkerDecorationCounts
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Debug-only. The e2e harness's action system: one broadcast carries a whole
 * list of steps and the app runs them back to back, pacing them itself. That
 * is the only way a test can land two edits inside one 500 ms batcher window,
 * because each adb broadcast costs 100-200 ms of round trip.
 *
 * Every step that touches the editor goes through the JS test hooks in
 * `markdown_js/src/editor.js` (`cmBridge.userType` / `userKey` / `userClear`),
 * which produce ordinary CM6 transactions, so the whole downstream path
 * (updateListener -> "changes" -> EditableBlock -> PageSession -> PageBatcher
 * -> mirror) behaves exactly as it does for a real keypress.
 *
 * Block references: "row" indexes session.rows at execution time (0 = title,
 * 1 = first body, -1 = last) or "id" names a block literally. Row indices are
 * how a script addresses blocks that Enter created, whose ids are random.
 *
 * Pacing: "burst" (default) runs steps back to back. "drained" waits for the
 * editor to have handled every event before the next step. A list that passes
 * drained but fails burst is a race, which is the whole point of the mode.
 *
 * Settle: after the last step, wait for zero events in flight, two frames,
 * and an idle batcher. Idle means the real 500 ms debounce fired on its own -
 * never force a flush here, that would change batch composition and hide
 * exactly the batching bugs these runs are looking for.
 */
object E2eActionRunner {
    private const val TAG = "E2E"

    private const val STEP_TIMEOUT_MS = 2_000L
    private const val SETTLE_TIMEOUT_MS = 8_000L
    private const val JS_CALL_TIMEOUT_MS = 2_000L

    private val REPORTED_KEYS = setOf("Enter", "Backspace", "Delete", "ArrowUp", "ArrowDown")

    // ---- run_steps -------------------------------------------------------

    suspend fun runSteps(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "run_steps needs page_id")
        val stepsArray = args.optJSONArray("steps") ?: JSONArray()
        val pace = args.optString("pace", "burst")
        if (pace != "burst" && pace != "drained") {
            throw CommandFailure("bad_args", "pace must be burst or drained, got '$pace'")
        }
        val settle = args.optBoolean("settle", true)

        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
        val staleBefore = E2eEditorRegistry.staleDrops()
        val unhandledKeys = JSONArray()

        for (i in 0 until stepsArray.length()) {
            val step = stepsArray.optJSONObject(i)
                ?: throw CommandFailure("bad_args", "step $i is not an object")
            try {
                runStep(session, step)
            } catch (e: CommandFailure) {
                throw stepFailure(i, step, e.detail)
            }
            val key = step.optString("op") == "key"
            if (key && lastKeyHandled == false) {
                unhandledKeys.put(JSONObject().put("step", i).put("key", step.optString("key", "")))
            }
            if (pace == "drained" && !waitDrained(SETTLE_TIMEOUT_MS)) {
                throw stepFailure(i, step, "the editor never drained its in-flight events")
            }
        }

        val settled = if (settle) awaitSettled(session) else false
        return JSONObject()
            .put("steps", stepsArray.length())
            .put("settled", settled)
            .put("pace", pace)
            .put("stale_drops", E2eEditorRegistry.staleDrops() - staleBefore)
            .put("inflight", E2eEditorRegistry.inflightEvents())
            .put("unhandled_keys", unhandledKeys)
    }

    private suspend fun runStep(session: PageSession, step: JSONObject) {
        when (step.optString("op", "")) {
            "type" -> {
                val blockId = resolveBlockId(session, step)
                val text = step.optString("text", "")
                val gap = step.optLong("gap_ms", 0L)
                if (gap <= 0L) {
                    typeIn(blockId, text)
                } else {
                    for (ch in codePoints(text)) {
                        typeIn(blockId, ch)
                        delay(gap)
                    }
                }
            }

            "key" -> {
                val blockId = resolveBlockId(session, step)
                val key = step.optString("key", "")
                if (key !in REPORTED_KEYS) {
                    throw CommandFailure("bad_args", "key must be one of $REPORTED_KEYS, got '$key'")
                }
                awaitEditor(blockId)
                lastKeyHandled = awaitJs<Boolean>(JS_CALL_TIMEOUT_MS) { cb -> Cm.userKey(blockId, key, cb) }
            }

            "caret" -> {
                val blockId = resolveBlockId(session, step)
                val offset = step.optInt("offset", 0)
                awaitEditor(blockId)
                withContext(Dispatchers.Main) { Cm.setSelection(blockId, offset, offset) }
            }

            "clear" -> {
                val blockId = resolveBlockId(session, step)
                awaitEditor(blockId)
                if (awaitJs<Boolean>(JS_CALL_TIMEOUT_MS) { cb -> Cm.userClear(blockId, cb) } == null) {
                    throw CommandFailure("timeout", "clear on $blockId never answered")
                }
            }

            "delete_block" -> {
                val index = resolveIndex(session, step)
                withContext(Dispatchers.Main) {
                    if (index <= 0 || index >= session.rows.size) {
                        throw CommandFailure("bad_args", "row $index is out of range")
                    }
                    session.onDeleteBlock(index)
                }
            }

            "move_up" -> {
                val index = resolveIndex(session, step)
                withContext(Dispatchers.Main) {
                    if (index <= 0 || index >= session.rows.size) {
                        throw CommandFailure("bad_args", "row $index is out of range")
                    }
                    session.onMoveUp(index)
                }
            }

            "move_down" -> {
                val index = resolveIndex(session, step)
                withContext(Dispatchers.Main) {
                    if (index <= 0 || index >= session.rows.size) {
                        throw CommandFailure("bad_args", "row $index is out of range")
                    }
                    session.onMoveDown(index)
                }
            }

            "pause" -> {
                val ms = step.optLong("ms", 0L)
                if (ms > 0L) delay(ms)
            }

            else -> throw CommandFailure("bad_args", "unknown op '${step.optString("op")}'")
        }
    }

    @Volatile
    private var lastKeyHandled: Boolean? = null

    private fun stepFailure(index: Int, step: JSONObject, reason: String): CommandFailure {
        val where = when {
            step.has("row") -> "row ${step.optInt("row")}"
            step.has("id") -> "id ${step.optString("id")}"
            else -> "no block"
        }
        val detail = "step $index (op=${step.optString("op")}, $where): $reason"
        Log.e(TAG, "run_steps failed: $detail")
        return CommandFailure("step_failed", detail)
    }

    // ---- block addressing ------------------------------------------------

    private suspend fun resolveBlockId(session: PageSession, step: JSONObject): String {
        val id = step.optString("id", "")
        if (id.isNotEmpty()) return id
        if (!step.has("row")) {
            throw CommandFailure("bad_args", "the step needs \"row\" or \"id\"")
        }
        val row = step.optInt("row")
        val deadline = System.currentTimeMillis() + STEP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val blockId = withContext(Dispatchers.Main) {
                val index = if (row < 0) session.rows.size + row else row
                session.rows.getOrNull(index)?.blockId
            }
            if (blockId != null) return blockId
            delay(10)
        }
        throw CommandFailure("timeout", "row $row never existed")
    }

    private suspend fun resolveIndex(session: PageSession, step: JSONObject): Int {
        val row = if (step.has("row")) {
            step.optInt("row")
        } else {
            val id = step.optString("id", "")
            if (id.isEmpty()) throw CommandFailure("bad_args", "the step needs \"row\" or \"id\"")
            val index = withContext(Dispatchers.Main) {
                session.rows.indexOfFirst { it.blockId == id }
            }
            if (index < 0) throw CommandFailure("bad_args", "no open row has block id $id")
            return index
        }
        val deadline = System.currentTimeMillis() + STEP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            val index = withContext(Dispatchers.Main) {
                if (row < 0) session.rows.size + row else row
            }
            if (index in 0 until withContext(Dispatchers.Main) { session.rows.size }) return index
            delay(10)
        }
        throw CommandFailure("timeout", "row $row never existed")
    }

    private fun codePoints(text: String): List<String> {
        val out = ArrayList<String>(text.length)
        var i = 0
        while (i < text.length) {
            val cp = text.codePointAt(i)
            val chars = Character.charCount(cp)
            out.add(text.substring(i, i + chars))
            i += chars
        }
        return out
    }

    // ---- JS calls (suspending wrappers over Cm's callbacks) --------------

    private suspend fun typeIn(blockId: String, text: String) {
        awaitEditor(blockId)
        val typed = awaitJs<Int>(JS_CALL_TIMEOUT_MS) { cb -> Cm.userType(blockId, text, cb) }
            ?: throw CommandFailure("timeout", "type into $blockId never answered")
        if (typed == 0 && text.isNotEmpty()) {
            throw CommandFailure("editor_not_open", "block $blockId has no live editor")
        }
    }

    /**
     * Wait until the block has a WebView at all. A block an Enter just
     * created gets one when its EditableBlock composes; before that Cm drops
     * a call silently, so a step that lands in the new block has to wait for
     * it the same way it waits for the row to exist. Waiting for actual
     * readiness is not needed: Cm queues a call made during the page load.
     */
    private suspend fun awaitEditor(blockId: String) {
        val deadline = System.currentTimeMillis() + STEP_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline) {
            if (Cm.hasEditor(blockId)) return
            delay(10)
        }
        throw CommandFailure("timeout", "block $blockId never got an editor")
    }

    private suspend fun <T> awaitJs(timeoutMs: Long, start: ((T) -> Unit) -> Unit): T? =
        withTimeoutOrNull(timeoutMs) {
            suspendCancellableCoroutine<T> { cont ->
                start { value -> if (cont.isActive) cont.resume(value) }
            }
        }

    // ---- settling --------------------------------------------------------

    private suspend fun waitDrained(budgetMs: Long): Boolean {
        val deadline = System.currentTimeMillis() + budgetMs
        while (System.currentTimeMillis() < deadline) {
            if (E2eEditorRegistry.inflightEvents() == 0) break
            delay(10)
        }
        if (E2eEditorRegistry.inflightEvents() != 0) return false
        // AndroidUiDispatcher carries Compose's frame clock, which is what
        // withFrameNanos needs; plain Dispatchers.Main does not have one.
        withContext(AndroidUiDispatcher.Main) { withFrameNanos { } }
        return true
    }

    /** Zero in flight, two frames, then an idle batcher (the debounce fired). */
    private suspend fun awaitSettled(session: PageSession): Boolean {
        val deadline = System.currentTimeMillis() + SETTLE_TIMEOUT_MS
        while (System.currentTimeMillis() < deadline && E2eEditorRegistry.inflightEvents() != 0) {
            delay(10)
        }
        if (E2eEditorRegistry.inflightEvents() != 0) return false
        withContext(AndroidUiDispatcher.Main) {
            withFrameNanos { }
            withFrameNanos { }
        }
        while (System.currentTimeMillis() < deadline) {
            if (session.isIdle() && E2eEditorRegistry.inflightEvents() == 0) return true
            delay(10)
        }
        return session.isIdle()
    }

    private suspend fun requireSession(pageId: String, budgetMs: Long): PageSession {
        val deadline = System.currentTimeMillis() + budgetMs
        while (System.currentTimeMillis() < deadline) {
            OpenPageRegistry.get(pageId)?.let { return it }
            delay(10)
        }
        throw CommandFailure("editor_not_open", "page $pageId is not open")
    }

    // ---- await_page_ready ------------------------------------------------

    suspend fun awaitPageReady(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "await_page_ready needs page_id")
        val budgetMs = args.optLong("timeout_ms", SETTLE_TIMEOUT_MS)
        val deadline = System.currentTimeMillis() + budgetMs
        var lastProblem = "the page never opened"
        while (System.currentTimeMillis() < deadline) {
            val session = OpenPageRegistry.get(pageId)
            if (session == null) {
                lastProblem = "page $pageId is not open"
                delay(20)
                continue
            }
            val blockIds = withContext(Dispatchers.Main) { session.rows.map { it.blockId } }
            // Ready means "the page can be typed into", which is what a person
            // waits for — not "every block has an editor".
            //
            // A block's editor is built the first time the block comes near the
            // viewport, so on a page taller than the screen the rest are
            // deliberately absent until they are scrolled to, or until a step
            // asks for one, which builds it (see Cm.withReady). Requiring all of
            // them measures the whole page rather than the page opening.
            //
            // Any editor will do, not specifically the top block's: a page can
            // reopen already scrolled down, and then the blocks on screen are
            // what matter. A step that wants a particular block reaches it
            // through Cm, which builds it on demand.
            val built = blockIds.count {
                E2eEditorRegistry.find(it) != null && Cm.isReady(it)
            }
            if (built > 0 || blockIds.isEmpty()) {
                return JSONObject()
                    .put("ready", true)
                    .put("blocks", blockIds.size)
                    .put("editors_built", built)
            }
            lastProblem = "no block has an editor yet (${blockIds.size} block(s) on the page)"
            delay(20)
        }
        throw CommandFailure("timeout", lastProblem)
    }

    // ---- await_block_text ------------------------------------------------

    suspend fun awaitBlockText(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        val blockId = args.optString("block_id", "")
        val wanted = args.optString("text", "")
        if (pageId.isEmpty() || blockId.isEmpty()) {
            throw CommandFailure("bad_args", "await_block_text needs page_id and block_id")
        }
        val budgetMs = args.optLong("timeout_ms", 6_000L)
        val deadline = System.currentTimeMillis() + budgetMs
        var lastSeen: String? = null
        while (System.currentTimeMillis() < deadline) {
            val rows = getBlocksForPageOrdered(pageId).getOrThrow()
            lastSeen = rows.firstOrNull { it.blockId == blockId }?.content
            if (lastSeen == wanted) {
                return JSONObject().put("text", lastSeen)
            }
            delay(20)
        }
        throw CommandFailure(
            "timeout",
            "expected ${JSONObject.quote(wanted)}, saw ${lastSeen?.let { JSONObject.quote(it) } ?: "no such block"}"
        )
    }

    // ---- editor_state ----------------------------------------------------

    suspend fun editorState(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "editor_state needs page_id")
        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
        val mirror = getBlocksForPageOrdered(pageId).getOrThrow().associateBy { it.blockId }
        val rows = withContext(Dispatchers.Main) {
            session.rows.map { Triple(it.blockId, it.isTitle, it.textFieldValue.text) }
        }
        val out = JSONArray()
        for ((blockId, isTitle, shadow) in rows) {
            val cm = awaitJs<String>(JS_CALL_TIMEOUT_MS) { cb -> Cm.getText(blockId, cb) }
            out.put(
                JSONObject()
                    .put("block_id", blockId)
                    .put("is_title", isTitle)
                    .put("shadow", shadow)
                    .put("cm", cm ?: JSONObject.NULL)
                    .put("mirror", mirror[blockId]?.content ?: JSONObject.NULL)
            )
        }
        return JSONObject()
            .put("rows", out)
            .put("stale_drops", E2eEditorRegistry.staleDrops())
            .put("inflight", E2eEditorRegistry.inflightEvents())
    }

    // ---- markers ---------------------------------------------------------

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
        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
        val selection = awaitJs<Pair<Int, Int>>(JS_CALL_TIMEOUT_MS) { cb ->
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
        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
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
        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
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

    /**
     * The marker state the UI derives its drawing from: both markers, whether
     * the span counts as a selection, and the per-block segments in document
     * order. This is what the badges and the highlight are computed from, so a
     * test can assert it the way web's tests assert on the badge elements.
     */
    suspend fun markerStateCommand(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "marker_state needs page_id")
        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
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

    /**
     * How many marker decorations the editor for [block_id] actually drew.
     * Web's tests count `.cm-marker-badge-1` and `.cm-marker-highlight` straight
     * out of the page; this is the same question asked across the bridge, since
     * an Android test has no DOM to look at.
     */
    suspend fun markerDecorations(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "marker_decorations needs block_id")
        awaitEditor(blockId)
        val counts = awaitJs<MarkerDecorationCounts>(JS_CALL_TIMEOUT_MS) { cb ->
            Cm.markerDecorationCounts(blockId, cb)
        } ?: throw CommandFailure("timeout", "block $blockId never answered with its decoration counts")
        return JSONObject()
            .put("badge1", counts.badge1)
            .put("badge2", counts.badge2)
            .put("highlight", counts.highlight)
    }

    // ---- wikilinks -------------------------------------------------------

    /**
     * The text drawn in each of [blockId]'s `.cm-wikilink` spans, in DOM
     * order. `[[PageNav|id]]` is supposed to draw the linked page's title.
     */
    suspend fun wikilinkLabels(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "wikilink_labels needs block_id")
        awaitEditor(blockId)
        val labels = awaitJs<List<String>>(JS_CALL_TIMEOUT_MS) { cb ->
            Cm.wikilinkLabels(blockId) { cb(it) }
        } ?: throw CommandFailure("timeout", "block $blockId never answered with its wikilink labels")
        return JSONObject().put("labels", JSONArray(labels))
    }

    // ---- groups ----------------------------------------------------------

    /**
     * Flip the hidden flag of the group whose start row is [blockId]. Same
     * function the group header's toggle button calls
     * (`PageSession.toggleGroupHidden`).
     */
    suspend fun toggleGroup(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        val blockId = args.optString("block_id", "")
        if (pageId.isEmpty() || blockId.isEmpty()) {
            throw CommandFailure("bad_args", "toggle_group needs page_id and block_id")
        }
        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
        withContext(Dispatchers.Main) { session.toggleGroupHidden(blockId) }
        return groupState(session)
    }

    /**
     * Delete the group whose span contains [blockId]. Same function the special
     * menu's "delete group" row calls (`PageSession.deleteGroupAtCaret`).
     */
    suspend fun deleteGroupAtCaret(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        val blockId = args.optString("block_id", "")
        if (pageId.isEmpty() || blockId.isEmpty()) {
            throw CommandFailure("bad_args", "delete_group_at_caret needs page_id and block_id")
        }
        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
        withContext(Dispatchers.Main) { session.deleteGroupAtCaret(blockId) }
        return groupState(session)
    }

    suspend fun groupStateCommand(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "group_state needs page_id")
        val session = requireSession(pageId, SETTLE_TIMEOUT_MS)
        return groupState(session)
    }

    /**
     * The page's rows as the group rules see them: each row's kind and the
     * group fields its meta carries, `hidden` as [groupRowVisuals] draws it (a
     * child of a collapsed group, or the group_end below it), and every group
     * span in row order. Read on Main because meta and the rows are Compose
     * state.
     */
    private suspend fun groupState(session: PageSession): JSONObject =
        withContext(Dispatchers.Main) {
            val rows = session.rows.toList()
            val visuals = groupRowVisuals(rows)
            val rowsJson = JSONArray()
            for ((index, row) in rows.withIndex()) {
                val kind = kindOf(row)
                rowsJson.put(
                    JSONObject()
                        .put("index", index)
                        .put("block_id", row.blockId)
                        .put("text", row.textFieldValue.text)
                        .put("is_title", row.isTitle)
                        .put(
                            "kind",
                            when (kind) {
                                is RowKind.Text -> "text"
                                is RowKind.GroupStart -> "start"
                                is RowKind.GroupEnd -> "end"
                            }
                        )
                        .put(
                            "group_id",
                            when (kind) {
                                is RowKind.Text -> JSONObject.NULL
                                is RowKind.GroupStart -> kind.groupId
                                is RowKind.GroupEnd -> kind.groupId
                            }
                        )
                        .put("hide_group", (kind as? RowKind.GroupStart)?.hideGroup ?: false)
                        .put("hidden", visuals[row.blockId]?.hidden ?: false)
                )
            }
            val spansJson = JSONArray()
            for (span in groupSpans(rows)) {
                spansJson.put(
                    JSONObject()
                        .put("group_id", span.groupId)
                        .put("start_index", span.startIdx)
                        .put("end_index", span.endIdx)
                        .put("start_block_id", rows[span.startIdx].blockId)
                        .put("end_block_id", rows[span.endIdx].blockId)
                        .put("hide_group", span.hideGroup)
                )
            }
            JSONObject().put("rows", rowsJson).put("spans", spansJson)
        }

    /** The clipboard text as the app would read it back. */
    suspend fun clipboardText(context: android.content.Context): JSONObject {
        val manager = context.getSystemService(android.content.ClipboardManager::class.java)
            ?: throw CommandFailure("not_ready", "the app has no ClipboardManager")
        val clip = manager.primaryClip
        val text = if (clip != null && clip.itemCount > 0) {
            clip.getItemAt(0).coerceToText(context).toString()
        } else {
            ""
        }
        return JSONObject().put("text", text)
    }

    // ---- focus_block -----------------------------------------------------

    /**
     * Focus a block's editor and answer only once it really has focus: the
     * view holds Android focus and CM6 reports DOM focus. Replying earlier
     * made the tester sleep before `adb shell input text` so the IME had time
     * to arrive; this removes that sleep.
     */
    suspend fun focusBlock(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "focus_block needs block_id")
        val webView = E2eEditorRegistry.find(blockId)
            ?: throw CommandFailure(
                "editor_not_open",
                "block $blockId has no live editor; is its page open?"
            )
        val offset = args.optInt("offset", -1)
        withContext(Dispatchers.Main) {
            if (offset >= 0) Cm.setSelection(blockId, offset, offset)
            Cm.focusKeepCaret(blockId)
            webView.requestFocus()
            webView.requestFocusFromTouch()
        }
        val budgetMs = args.optLong("timeout_ms", STEP_TIMEOUT_MS)
        val deadline = System.currentTimeMillis() + budgetMs
        while (System.currentTimeMillis() < deadline) {
            val viewFocused = withContext(Dispatchers.Main) { webView.hasFocus() }
            val cmFocused = awaitJs<Boolean>(500) { cb -> Cm.hasFocus(blockId, cb) } ?: false
            if (viewFocused && cmFocused) return JSONObject().put("focused", true)
            delay(10)
        }
        val viewFocused = withContext(Dispatchers.Main) { webView.hasFocus() }
        val cmFocused = awaitJs<Boolean>(500) { cb -> Cm.hasFocus(blockId, cb) }
        Log.w(
            TAG,
            "focus_block failed block=$blockId viewFocused=$viewFocused cmFocused=$cmFocused " +
                "windowHasFocus=${webView.hasWindowFocus()}",
        )
        throw CommandFailure("not_ready", "block $blockId never took focus within ${budgetMs}ms")
    }

    // ---- tap / double_tap ------------------------------------------------

    /** One real tap on a block's editor, at `fraction` along its text (0..1). */
    suspend fun tap(args: JSONObject): JSONObject =
        tapAt(args, taps = 1, gapMs = 0L)

    /** Two real taps on a block's editor, `gap_ms` apart, at `fraction` along its text. */
    suspend fun doubleTap(args: JSONObject): JSONObject =
        tapAt(args, taps = 2, gapMs = args.optLong("gap_ms", 80L))

    /**
     * Real taps on a block's editor, dispatched as touch events into the
     * window, the way a finger's are. The live suite may not use `adb shell
     * input tap`, so the taps come from inside the app.
     *
     * The point is `fraction` along the block's text (0 = start, 1 = end),
     * measured from the text's own box in the DOM, vertically centered on the
     * line, so the tap lands in the text. A tap's caret placement is the
     * native one, which is what the double-tap guard in editor_host.html (and
     * interceptDoubleTap on the Compose side) are about: a tap puts the caret
     * somewhere, a double tap elsewhere must put it back.
     *
     * Answers the point and the selection right after the taps.
     */
    private suspend fun tapAt(args: JSONObject, taps: Int, gapMs: Long): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "tap needs block_id")
        val webView = E2eEditorRegistry.find(blockId)
            ?: throw CommandFailure(
                "editor_not_open",
                "block $blockId has no live editor; is its page open?"
            )
        val fraction = args.optDouble("fraction", 0.6).coerceIn(0.0, 1.0)
        val holdMs = args.optLong("hold_ms", 30L).coerceIn(1L, 500L)
        val script = """
            (function () {
              var box = document.querySelector('[data-block-id="' + ${JSONObject.quote(blockId)} + '"]');
              if (!box) return "";
              var line = box.querySelector('.cm-line');
              if (!line) return "";
              var r = line.getBoundingClientRect();
              if (r.width <= 0 || r.height <= 0) return "";
              var tr = r;
              try {
                var range = document.createRange();
                range.selectNodeContents(line);
                var rr = range.getBoundingClientRect();
                if (rr.width > 0) tr = rr;
              } catch (e) {}
              var x = tr.left + tr.width * $fraction;
              var y = r.top + r.height / 2;
              return x + "," + y + "," + window.devicePixelRatio;
            })()
        """.trimIndent()
        val parts = evalJs(webView, script)?.trim('"')?.split(",") ?: emptyList()
        if (parts.size != 3) {
            throw CommandFailure("not_ready", "block $blockId has no laid-out line to tap")
        }
        val cssX = parts[0].toDoubleOrNull()
        val cssY = parts[1].toDoubleOrNull()
        val dpr = parts[2].toDoubleOrNull()
        if (cssX == null || cssY == null || dpr == null) {
            throw CommandFailure("not_ready", "block $blockId gave no tap point: ${parts.joinToString(",")}")
        }
        var tapX = 0f
        var tapY = 0f
        withContext(Dispatchers.Main) {
            val root = webView.rootView
            val locWeb = IntArray(2)
            webView.getLocationInWindow(locWeb)
            val locRoot = IntArray(2)
            root.getLocationInWindow(locRoot)
            tapX = (locWeb[0] - locRoot[0]) + (cssX * dpr).toFloat()
            tapY = (locWeb[1] - locRoot[1]) + (cssY * dpr).toFloat()
            for (i in 0 until taps) {
                if (i > 0) waitUntilUptime(SystemClock.uptimeMillis() + gapMs)
                val t0 = SystemClock.uptimeMillis()
                dispatchTouch(root, t0, t0, MotionEvent.ACTION_DOWN, tapX, tapY)
                waitUntilUptime(t0 + holdMs)
                dispatchTouch(root, t0, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, tapX, tapY)
            }
            // Let native caret placement, the guard's 150 ms restore and the
            // Compose menu open land.
            delay(if (taps > 1) 400 else 300)
        }
        val selection = awaitJs<Pair<Int, Int>>(JS_CALL_TIMEOUT_MS) { cb ->
            Cm.getSelection(blockId) { anchor, head -> cb(anchor to head) }
        }
        val selJson = if (selection == null) JSONObject.NULL else JSONArray().put(selection.first).put(selection.second)
        return JSONObject()
            .put("x", tapX.toDouble())
            .put("y", tapY.toDouble())
            .put("selection", selJson)
    }

    /**
     * Spin until the uptime clock (the one MotionEvent times use) reaches
     * [until]. `delay` on Main overshoots by a frame, which put a 260 ms gap
     * at 310 ms — outside doubleTapTimeoutMillis — so the tap timing has to
     * come from the clock the taps do.
     */
    private fun waitUntilUptime(until: Long) {
        while (SystemClock.uptimeMillis() < until) {
            Thread.sleep(1)
        }
    }

    // ---- press_menu_button ------------------------------------------------

    /**
     * Press a button of the special menu the way a finger does: a real down/up
     * touch at the centre of the button's on-screen box, dispatched into the
     * window so Compose's own clickable runs the real onClick (for "Marker 1"
     * that is ViewPage.placeMarker(1)). The box comes from
     * E2eSpecialMenuBridge, which the menu's buttons record while composed.
     *
     * `after_ms` waits that long after the button is on screen before pressing,
     * the way a user reads the menu before pressing.
     */
    suspend fun pressMenuButton(args: JSONObject): JSONObject {
        val label = args.optString("label", "")
        if (label.isEmpty()) throw CommandFailure("bad_args", "press_menu_button needs label")
        val afterMs = args.optLong("after_ms", 0L)
        val budgetMs = args.optLong("timeout_ms", STEP_TIMEOUT_MS)
        val deadline = System.currentTimeMillis() + budgetMs
        var rect = E2eSpecialMenuBridge.boundsOf(label)
        while (rect == null) {
            if (System.currentTimeMillis() >= deadline) {
                throw CommandFailure("not_ready", "the special menu has no button labelled '$label'")
            }
            delay(20)
            rect = E2eSpecialMenuBridge.boundsOf(label)
        }
        if (afterMs > 0) delay(afterMs)
        // The keyboard and the menu's own layout can move the button while the
        // menu appears; press it only where two reads in a row agree.
        while (true) {
            delay(60)
            val next = E2eSpecialMenuBridge.boundsOf(label)
                ?: throw CommandFailure("not_ready", "the special menu's '$label' button went away before it was pressed")
            if (next == rect) break
            rect = next
            if (System.currentTimeMillis() >= deadline) {
                throw CommandFailure("not_ready", "the special menu's '$label' button never settled")
            }
        }
        val bounds = rect
        var cx = 0f
        var cy = 0f
        withContext(Dispatchers.Main) {
            val root = E2eSpecialMenuBridge.rootView
                ?: throw CommandFailure("not_ready", "the special menu is not attached to a window")
            val locRoot = IntArray(2)
            root.getLocationInWindow(locRoot)
            cx = bounds.exactCenterX() - locRoot[0]
            cy = bounds.exactCenterY() - locRoot[1]
            val t0 = SystemClock.uptimeMillis()
            dispatchTouch(root, t0, t0, MotionEvent.ACTION_DOWN, cx, cy)
            waitUntilUptime(t0 + 30)
            dispatchTouch(root, t0, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, cx, cy)
        }
        // The button's onClick starts a Main coroutine (placeMarker) that reads
        // the caret and writes the marker; give it time to finish.
        delay(400)
        return JSONObject().put("label", label).put("x", cx.toDouble()).put("y", cy.toDouble())
    }

    private suspend fun evalJs(webView: WebView, script: String): String? =
        withTimeoutOrNull(JS_CALL_TIMEOUT_MS) {
            withContext(Dispatchers.Main) {
                suspendCancellableCoroutine<String?> { cont ->
                    webView.evaluateJavascript(script) { value ->
                        if (cont.isActive) cont.resume(value)
                    }
                }
            }
        }

    private fun dispatchTouch(root: View, downTime: Long, eventTime: Long, action: Int, x: Float, y: Float) {
        val props = arrayOf(MotionEvent.PointerProperties().apply {
            id = 0
            toolType = MotionEvent.TOOL_TYPE_FINGER
        })
        val coords = arrayOf(MotionEvent.PointerCoords().apply {
            this.x = x
            this.y = y
            pressure = 1f
            size = 1f
        })
        val ev = MotionEvent.obtain(
            downTime, eventTime, action, 1, props, coords,
            0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0
        )
        try {
            root.dispatchTouchEvent(ev)
        } finally {
            ev.recycle()
        }
    }
}
