package z.zndroid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import uniffi.protocol.Col
import uniffi.protocol.ColumnValue
import uniffi.protocol.EditColInRowWhereIn
import uniffi.protocol.GetDataIn
import uniffi.protocol.InsertDataIn
import uniffi.protocol.SelectArgument
import uniffi.protocol.SelectArguments
import z.zndroid.db.reads.getBlocksForPageOrdered
import z.zndroid.db.reads.getMenuPages
import z.zndroid.db.reads.getPageIsDisabled
import z.zndroid.sync.owner_of_interacting_with_server.ConnState
import z.zndroid.sync.owner_of_interacting_with_server.connState
import z.zndroid.sync.owner_of_interacting_with_server.setConnState
import java.io.File

/**
 * Debug-only. The e2e harness's one door to the app: `adb shell am broadcast`
 * names a command, and the reply is a JSON file the tester reads back.
 *
 * Android's version of the web client's `window.__*__` test hooks
 * (`cqrs_state_synchronization/web_interface/src/expose_methods_for_testing/`).
 * Web fills a window global; Android can't, so the reply goes to
 * `files/e2e_out/<req>.json` (written to a tmp file, then renamed).
 *
 * Transport:
 *   -a z.zndroid.debug.E2E  -p z.zndroid
 *   --es cmd <name>
 *   --es req <id>            reply file name, chosen by the tester
 *   --es args_b64 <base64>   optional; base64 of {"args":{...}}
 *
 * Every call answers, including an unknown command, so a typo in the tester
 * fails fast instead of hanging the poll.
 *
 * Reply: {"ok":true,"data":{...}} or {"ok":false,"error":"<code>","detail":"..."}
 * Codes: unknown_cmd, bad_args, editor_not_open, not_ready, internal.
 * One logcat line per call: `E2E cmd=<name> req=<id> ok=<bool>`.
 */
class E2eReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ACTION_E2E) return
        val cmd = intent.getStringExtra(EXTRA_CMD)
        val req = intent.getStringExtra(EXTRA_REQ)
        if (cmd.isNullOrEmpty() || req.isNullOrEmpty()) {
            Log.e(TAG, "E2E ignoring a broadcast with no cmd or no req")
            return
        }
        val args = decodeArgs(intent.getStringExtra(EXTRA_ARGS_B64))
        val outDir = File(context.filesDir, OUT_DIR).apply { mkdirs() }
        val pending = goAsync()
        // Commands that run a whole step list (or wait for the app to settle)
        // can take seconds. Holding the broadcast open that long risks the
        // broadcast watchdog, so for those the reply is written by the
        // coroutine and the broadcast is finished immediately. The tester
        // polls for the reply file either way.
        val finishesEarly = cmd in LONG_COMMANDS
        CoroutineScope(Dispatchers.IO + SupervisorJob()).launch {
            val reply = try {
                runCommand(cmd, args)
            } catch (e: CommandFailure) {
                failure(e.code, e.detail)
            } catch (e: Throwable) {
                Log.e(TAG, "E2E cmd=$cmd req=$req threw", e)
                failure("internal", e.message ?: e.toString())
            }
            writeReply(outDir, req, reply)
            Log.i(TAG, "E2E cmd=$cmd req=$req ok=${reply.optBoolean("ok", false)}")
            if (!finishesEarly) pending.finish()
        }
        if (finishesEarly) pending.finish()
    }

    private suspend fun runCommand(cmd: String, args: JSONObject): JSONObject = when (cmd) {
        "ping" -> success(JSONObject().put("contract", CONTRACT).put("commands", JSONArray(COMMANDS)))

        "conn_state" -> success(JSONObject().put("state", connState.value.name))

        "client_state" -> {
            ready()
            success(
                JSONObject()
                    .put("user_id", readKv("user_id") ?: "")
                    .put("drift_version", readKv("client_drift_version") ?: "")
                    .put("server_url", readKv("server_url") ?: "")
                    .put("page_count", DbManager.getPages().getOrThrow().size)
            )
        }

        "pages" -> {
            ready()
            val out = JSONArray()
            for (page in getMenuPages().getOrThrow()) {
                out.put(
                    JSONObject()
                        .put("page_id", page.pageId)
                        .put("title", page.title)
                        .put("disabled", getPageIsDisabled(page.pageId).getOrElse { false })
                )
            }
            success(JSONObject().put("pages", out))
        }

        "blocks" -> {
            ready()
            val pageId = requireString(args, "page_id")
            val out = JSONArray()
            for (row in getBlocksForPageOrdered(pageId).getOrThrow()) {
                out.put(
                    JSONObject()
                        .put("block_id", row.blockId)
                        .put("text", row.content)
                        .put("is_title", row.isTitle)
                )
            }
            success(JSONObject().put("blocks", out))
        }

        // Replies only once the editor really holds focus, so a tester can
        // type straight after it without a settle sleep.
        "focus_block" -> success(E2eActionRunner.focusBlock(args))

        // The action system: one broadcast, many steps, in-app pacing.
        "run_steps" -> success(E2eActionRunner.runSteps(args))
        "await_page_ready" -> success(E2eActionRunner.awaitPageReady(args))
        "await_block_text" -> success(E2eActionRunner.awaitBlockText(args))
        "editor_state" -> success(E2eActionRunner.editorState(args))

        "kv" -> {
            ready()
            val op = requireString(args, "op")
            val key = requireString(args, "key")
            when (op) {
                "get" -> success(JSONObject().put("value", readKv(key) ?: JSONObject.NULL))
                "set" -> {
                    writeKv(key, requireString(args, "value"))
                    success(JSONObject())
                }
                else -> throw CommandFailure("bad_args", "kv op must be get or set, got '$op'")
            }
        }

        "enter_lonewolf" -> {
            val next = when (connState.value) {
                ConnState.Connected, ConnState.LoggingIn, ConnState.Lonewolf -> ConnState.Lonewolf
                else -> ConnState.LonewolfAndOffline
            }
            setConnState(next)
            success(JSONObject().put("state", next.name))
        }

        "outbox" -> {
            ready()
            val rows = DbManager.getData(GetDataIn(
                "client_love_letter",
                SelectArguments.Single(SelectArgument.All),
                listOf("id")
            )).getOrThrow().rows
            success(JSONObject().put("unsent_letters", rows.size))
        }

        else -> throw CommandFailure("unknown_cmd", "no such command: $cmd")
    }

    private suspend fun ready() {
        DbManager.awaitReady()
    }

    private suspend fun readKv(key: String): String? {
        val rows = DbManager.getData(GetDataIn(
            "key_value_storage",
            SelectArguments.Single(SelectArgument.XEqualY("key", key)),
            listOf("value")
        )).getOrNull()?.rows ?: return null
        return (rows.firstOrNull()?.cols?.firstOrNull() as? Col.Text)?.v1
    }

    private suspend fun writeKv(key: String, value: String) {
        DbManager.withTransaction {
            val existing = DbManager.getData(GetDataIn(
                "key_value_storage",
                SelectArguments.Single(SelectArgument.XEqualY("key", key)),
                emptyList()
            )).getOrThrow()
            if (existing.rows.firstOrNull() != null) {
                DbManager.editColInRowWhere(EditColInRowWhereIn(
                    tableName = "key_value_storage",
                    whereClause = SelectArguments.Single(SelectArgument.XEqualY("key", key)),
                    column = "value",
                    newValue = Col.Text(value)
                )).getOrThrow()
            } else {
                DbManager.insertData(InsertDataIn(
                    "key_value_storage",
                    listOf(
                        ColumnValue("key", Col.Text(key)),
                        ColumnValue("value", Col.Text(value))
                    )
                )).getOrThrow()
            }
        }.getOrThrow()
    }

    private fun decodeArgs(raw: String?): JSONObject {
        if (raw.isNullOrEmpty()) return JSONObject()
        return try {
            val decoded = String(Base64.decode(raw, Base64.NO_WRAP))
            JSONObject(decoded).optJSONObject("args") ?: JSONObject()
        } catch (e: Exception) {
            Log.w(TAG, "E2E args_b64 did not decode as JSON; treating as no args", e)
            JSONObject()
        }
    }

    private fun requireString(args: JSONObject, name: String): String {
        val value = args.optString(name, "")
        if (value.isEmpty()) throw CommandFailure("bad_args", "missing arg '$name'")
        return value
    }

    private fun success(data: JSONObject): JSONObject =
        JSONObject().put("ok", true).put("data", data)

    private fun failure(code: String, detail: String?): JSONObject =
        JSONObject().put("ok", false).put("error", code).put("detail", detail ?: "")

    /** Tmp file then rename, so the tester never reads a half-written reply. */
    private fun writeReply(outDir: File, req: String, reply: JSONObject) {
        try {
            val target = File(outDir, "$req.json")
            val tmp = File(outDir, "$req.json.tmp")
            tmp.writeText(reply.toString())
            if (!tmp.renameTo(target)) {
                target.writeText(reply.toString())
                tmp.delete()
            }
        } catch (e: Exception) {
            Log.e(TAG, "E2E could not write the reply for $req", e)
        }
    }

    companion object {
        private const val TAG = "E2E"
        private const val CONTRACT = 2
        private const val OUT_DIR = "e2e_out"

        const val ACTION_E2E = "z.zndroid.debug.E2E"
        const val EXTRA_CMD = "cmd"
        const val EXTRA_REQ = "req"
        const val EXTRA_ARGS_B64 = "args_b64"

        private val COMMANDS = listOf(
            "ping",
            "conn_state",
            "client_state",
            "pages",
            "blocks",
            "focus_block",
            "run_steps",
            "await_page_ready",
            "await_block_text",
            "editor_state",
            "kv",
            "enter_lonewolf",
            "outbox",
        )

        /** Commands that answer asynchronously; see onReceive. */
        private val LONG_COMMANDS = setOf(
            "run_steps",
            "await_page_ready",
            "await_block_text",
            "editor_state",
            "focus_block",
        )
    }
}

/** Codes the tester keys off. `detail` says what actually went wrong. */
class CommandFailure(val code: String, val detail: String) : Exception(detail)