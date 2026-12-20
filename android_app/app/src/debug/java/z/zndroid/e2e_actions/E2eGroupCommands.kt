package z.zndroid.e2e_actions

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import z.zndroid.CommandFailure
import z.zndroid.E2eActionRunner
import z.zndroid.editor.PageSession
import z.zndroid.editor.RowKind
import z.zndroid.editor.groupRowVisuals
import z.zndroid.editor.groupSpans
import z.zndroid.editor.kindOf

/**
 * Debug-only. The e2e group commands: toggle_group, delete_group_at_caret,
 * group_state. They call the same functions the group header's toggle button
 * and the special menu's "delete group" row call, so a test drives the app's
 * own entry points.
 */
object E2eGroupCommands {

    // ---- toggle_group / delete_group_at_caret ----------------------------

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
        val session = E2eActionRunner.requireSession(pageId, E2eActionRunner.SETTLE_TIMEOUT_MS)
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
        val session = E2eActionRunner.requireSession(pageId, E2eActionRunner.SETTLE_TIMEOUT_MS)
        withContext(Dispatchers.Main) { session.deleteGroupAtCaret(blockId) }
        return groupState(session)
    }

    // ---- group_state -----------------------------------------------------

    suspend fun groupStateCommand(args: JSONObject): JSONObject {
        val pageId = args.optString("page_id", "")
        if (pageId.isEmpty()) throw CommandFailure("bad_args", "group_state needs page_id")
        val session = E2eActionRunner.requireSession(pageId, E2eActionRunner.SETTLE_TIMEOUT_MS)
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
}
