package z.zndroid.e2e_actions

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import z.zndroid.CommandFailure
import z.zndroid.E2eActionRunner
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.markdown_conversion.Cm
import z.zndroid.editor.E2eEditorRegistry
import z.zndroid.editor.OpenPageRegistry
import z.zndroid.complex_state.page_input_queue.ReceivingInput
import z.zndroid.complex_state.page_input_queue.CaretPlace
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle

/**
 * Debug-only. The e2e commands that wait for the editor or read its state:
 * await_page_ready, await_block_text, editor_state, focus_block. The shared
 * helpers (requireSession, awaitJs, timeouts) live in E2eActionRunner.
 */
object E2eEditorCommands {

    // ---- await_page_ready ------------------------------------------------

    suspend fun awaitPageReady(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "await_page_ready needs page_id")
        val budgetMs = args.optLong("timeout_ms", E2eActionRunner.SETTLE_TIMEOUT_MS)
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
        val session = E2eActionRunner.requireSession(pageId, E2eActionRunner.SETTLE_TIMEOUT_MS)
        val mirror = getBlocksForPageOrdered(pageId).getOrThrow().associateBy { it.blockId }
        val rows = withContext(Dispatchers.Main) {
            session.rows.map { Triple(it.blockId, it.isTitle, it.textFieldValue.text) }
        }
        val out = JSONArray()
        for ((blockId, isTitle, shadow) in rows) {
            val cm = E2eActionRunner.awaitJs<String>(E2eActionRunner.JS_CALL_TIMEOUT_MS) { cb -> Cm.getText(blockId, cb) }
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

    // ---- focus_block -----------------------------------------------------

    /** What a tap does: caret in the block and keyboard up. Answers once applied. */
    suspend fun focusBlock(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "focus_block needs block_id")
        E2eEditorRegistry.find(blockId)
            ?: throw CommandFailure(
                "editor_not_open",
                "block $blockId has no live editor; is its page open?"
            )
        val caller = plexgetPageInputQueueCallerHandle()
            ?: throw CommandFailure("not_ready", "the page input queue is not running")
        val offset = args.optInt("offset", -1)
        val at = if (offset >= 0) offset else Cm.getSelection(blockId)?.second ?: 0
        Cm.markFocused(blockId)
        caller.pushUserPointedAtEditor(blockId, CaretPlace.At(at))
        ReceivingInput.turnOn(blockId)
        val budgetMs = args.optLong("timeout_ms", E2eActionRunner.STEP_TIMEOUT_MS)
        if (!E2eActionRunner.awaitQueueDrained(blockId, budgetMs)) {
            throw CommandFailure("not_ready", "block $blockId never took the caret within ${budgetMs}ms")
        }
        return JSONObject().put("focused", true)
    }
}
