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
import z.zndroid.db.reads.MenuPageRow
import z.zndroid.actions.createNewPage
import z.zndroid.actions.renamePage
import z.zndroid.sync.owner_of_interacting_with_server.ConnState
import z.zndroid.sync.owner_of_interacting_with_server.connState
import z.zndroid.sync.owner_of_interacting_with_server.setConnState
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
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
                runCommand(context.applicationContext, cmd, args)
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

    private suspend fun runCommand(appContext: Context, cmd: String, args: JSONObject): JSONObject {
        return when (cmd) {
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
                    .put("world_reset_count", z.zndroid.sync.owner_of_interacting_with_server.worldResetTick.value)
            )
        }

        "create_page" -> {
            ready()
            val title = requireString(args, "title")
            val beforeIds = getMenuPages().getOrThrow().map { it.pageId }.toSet()
            createNewPage(title).getOrThrow()
            val afterPages = getMenuPages().getOrThrow()
            val matches = afterPages.filter { it.title == title && it.pageId !in beforeIds }
            if (matches.size != 1) {
                throw CommandFailure("internal", "Expected 1 new page with title '$title', found ${matches.size}: ${matches.map { it.title }}")
            }
            success(JSONObject().put("page_id", matches[0].pageId))
        }

        "rename_page" -> {
            ready()
            val pageId = requireString(args, "page_id")
            val title = requireString(args, "title")
            renamePage(pageId, title).getOrThrow()
            success(JSONObject())
        }

        // The same two functions the menu's eye and the Disabled Pages eye call,
        // so a test drives the app's own entry points instead of the tables.
        "disable_page" -> {
            ready()
            val pageId = requireString(args, "page_id")
            z.zndroid.actions.disablePage(pageId).getOrThrow()
            success(JSONObject().put("page_id", pageId).put("disabled", true))
        }

        "enable_page" -> {
            ready()
            val pageId = requireString(args, "page_id")
            z.zndroid.actions.enablePage(pageId).getOrThrow()
            success(JSONObject().put("page_id", pageId).put("disabled", false))
        }

        "nav_state" -> {
            val reader = E2eNavBridge.navState
                ?: throw CommandFailure("not_ready", "E2eNavBridge not registered")
            val state = withContext(Dispatchers.Main) { reader() }
            success(state)
        }

        "open_page" -> {
            ready()
            val pageId = requireString(args, "page_id")
            val pages = getMenuPages().getOrThrow()
            if (pages.none { it.pageId == pageId }) {
                throw CommandFailure("bad_args", "page_id $pageId not in getMenuPages")
            }
            val openFn = E2eNavBridge.openPage
                ?: throw CommandFailure("not_ready", "E2eNavBridge openPage not registered")
            withContext(Dispatchers.Main) { openFn(pageId) }
            val readyArgs = JSONObject().put("page_id", pageId)
            E2eActionRunner.awaitPageReady(readyArgs)
            val blocks = getBlocksForPageOrdered(pageId).getOrThrow()
            val state = withContext(Dispatchers.Main) { E2eNavBridge.navState?.invoke() ?: JSONObject() }
            success(state.put("blocks", blocks.size))
        }

        "go_back" -> {
            val reader = E2eNavBridge.navState
                ?: throw CommandFailure("not_ready", "E2eNavBridge not registered")
            val beforeState = withContext(Dispatchers.Main) { reader() }
            val beforeRoute = beforeState.optString("route", "")
            val beforeDepth = beforeState.optInt("depth", 0)
            if (beforeDepth <= 1 || beforeRoute == "nav_page") {
                throw CommandFailure("bad_args", "cannot go back from root route '$beforeRoute'")
            }
            val backFn = E2eNavBridge.goBack
                ?: throw CommandFailure("not_ready", "E2eNavBridge goBack not registered")
            withContext(Dispatchers.Main) { backFn() }
            val deadline = System.currentTimeMillis() + 3000L
            var currentState = beforeState
            while (System.currentTimeMillis() < deadline) {
                delay(20)
                currentState = withContext(Dispatchers.Main) { reader() }
                if (currentState.optString("route", "") != beforeRoute || currentState.optInt("depth", 0) < beforeDepth) {
                    val res = success(currentState)
                    return res
                }
            }
            throw CommandFailure("timeout", "go_back failed to change destination from $beforeRoute")
        }

        "await_pages" -> {
            ready()
            val presentArr = args.optJSONArray("present") ?: JSONArray()
            val absentArr = args.optJSONArray("absent") ?: JSONArray()
            val presentTitles = mutableListOf<String>()
            for (i in 0 until presentArr.length()) presentTitles.add(presentArr.getString(i))
            val absentTitles = mutableListOf<String>()
            for (i in 0 until absentArr.length()) absentTitles.add(absentArr.getString(i))

            val budgetMs = args.optLong("timeout_ms", 6000L)
            val deadline = System.currentTimeMillis() + budgetMs
            var lastSeenTitles = emptyList<String>()
            while (System.currentTimeMillis() < deadline) {
                val menuPages = getMenuPages().getOrThrow()
                lastSeenTitles = menuPages.map { it.title }
                val hasAllPresent = presentTitles.all { pt -> menuPages.any { it.title == pt } }
                val hasNoAbsent = absentTitles.all { at -> menuPages.none { it.title == at } }
                if (hasAllPresent && hasNoAbsent) {
                    val res = success(JSONObject().put("pages", JSONArray(lastSeenTitles)))
                    return res
                }
                delay(20)
            }
            throw CommandFailure("timeout", "await_pages timed out. Present wanted $presentTitles, absent wanted none of $absentTitles. Last seen titles: $lastSeenTitles")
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

        // The read behind the Disabled Pages screen, split the way the screen
        // splits it. Lets a test check the list without driving Compose.
        "disabled_pages" -> {
            ready()
            val rows = z.zndroid.db.reads.getDisabledPages().getOrThrow()
            val mainMenu = JSONArray()
            val other = JSONArray()
            for (row in rows) {
                val entry = JSONObject()
                    .put("page_id", row.pageId)
                    .put("title", row.title)
                if (row.isMainMenuPage) mainMenu.put(entry) else other.put(entry)
            }
            success(JSONObject().put("main_menu", mainMenu).put("other", other))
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

        // Real taps on a block's editor, dispatched into the window from inside
        // the app (the live suite may not use `adb shell input tap`).
        "tap" -> success(E2eActionRunner.tap(args))
        "double_tap" -> success(E2eActionRunner.doubleTap(args))
        "press_menu_button" -> success(E2eActionRunner.pressMenuButton(args))

        // The action system: one broadcast, many steps, in-app pacing.
        "run_steps" -> success(E2eActionRunner.runSteps(args))
        "await_page_ready" -> success(E2eActionRunner.awaitPageReady(args))
        "await_block_text" -> success(E2eActionRunner.awaitBlockText(args))
        "editor_state" -> success(E2eActionRunner.editorState(args))

        // Markers. These call the same functions the special menu's marker
        // buttons and the marker menu's Copy/Cut/Delete call, so a test drives
        // the app's own entry points rather than a shortcut around them.
        "place_marker" -> success(E2eActionRunner.placeMarker(args))
        "clear_markers" -> success(E2eActionRunner.clearMarkers(args))
        "marker_action" -> success(E2eActionRunner.markerAction(appContext, args))
        // marker_action also takes op "group" (the marker menu's Group button).
        "toggle_group" -> success(E2eActionRunner.toggleGroup(args))
        "delete_group_at_caret" -> success(E2eActionRunner.deleteGroupAtCaret(args))
        "group_state" -> success(E2eActionRunner.groupStateCommand(args))
        "marker_state" -> success(E2eActionRunner.markerStateCommand(args))
        "marker_decorations" -> success(E2eActionRunner.markerDecorations(args))
        "wikilink_labels" -> success(E2eActionRunner.wikilinkLabels(args))
        "clipboard_text" -> success(E2eActionRunner.clipboardText(appContext))

        // Run one in-app dev check by id (the same list Dev Tools runs), or all
        // of them when no id is given. Returns each check's status and message.
        "run_dev_check" -> {
            ready()
            val id = args.optString("id", "")
            val out = JSONArray()
            val results = if (id.isEmpty()) {
                z.zndroid.Tests.DevCheckRegistry.checks.map { z.zndroid.Tests.DevCheckRegistry.runOne(it.id) }
            } else {
                listOf(z.zndroid.Tests.DevCheckRegistry.runOne(id))
            }
            for (r in results) {
                out.put(
                    JSONObject()
                        .put("id", r.id)
                        .put("name", r.name)
                        .put("status", r.status.name)
                        .put("message", r.message)
                        .put("detail", r.detail ?: JSONObject.NULL)
                )
            }
            success(JSONObject().put("results", out))
        }

        // The milestones of the most recent page open, measured inside the app
        // so no adb round trip sits inside the number. See PageLoadTiming.
        "page_load_timing" -> {
            val record = z.zndroid.log.PageLoadTiming.last()
                ?: throw CommandFailure("not_ready", "no page has finished loading yet")
            success(record)
        }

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

        "reset_world" -> {
            val link = z.zndroid.sync.owner_of_interacting_with_server.currentLink()
                ?: throw CommandFailure("not_ready", "no server connection")
            val info = link.resetWorld()
            success(JSONObject().put("drift_version", info.driftVersion))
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
            "reset_world",
            "outbox",
            "create_page",
            "rename_page",
            "disable_page",
            "enable_page",
            "disabled_pages",
            "nav_state",
            "open_page",
            "go_back",
            "await_pages",
            "place_marker",
            "clear_markers",
            "marker_action",
            "toggle_group",
            "delete_group_at_caret",
            "group_state",
            "marker_state",
            "marker_decorations",
            "wikilink_labels",
            "clipboard_text",
            "page_load_timing",
            "run_dev_check",
            "tap",
            "double_tap",
            "press_menu_button",
        )

        /** Commands that answer asynchronously; see onReceive. */
        private val LONG_COMMANDS = setOf(
            "run_steps",
            "await_page_ready",
            "await_block_text",
            "editor_state",
            "focus_block",
            "open_page",
            "go_back",
            "await_pages",
            "place_marker",
            "clear_markers",
            "marker_action",
            "toggle_group",
            "delete_group_at_caret",
            "group_state",
            "marker_state",
            "marker_decorations",
            "wikilink_labels",
            "clipboard_text",
            "run_dev_check",
            "tap",
            "double_tap",
            "press_menu_button",
        )
    }
}

/** Codes the tester keys off. `detail` says what actually went wrong. */
class CommandFailure(val code: String, val detail: String) : Exception(detail)