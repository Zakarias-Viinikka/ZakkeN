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
import org.json.JSONObject
import z.zndroid.e2e_actions.E2eEditorCommands
import z.zndroid.e2e_actions.E2eGroupCommands
import z.zndroid.e2e_actions.E2eMarkerCommands
import z.zndroid.e2e_actions.E2eTapAndMenuCommands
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
 *
 * The command bodies live outside this file: the page and nav ones in
 * e2e_commands_for_pages.kt, the app-state ones in e2e_commands_for_state.kt,
 * and the editor / marker / group / tap ones in the e2e_actions objects.
 * runCommand just tries each group in turn.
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
        e2eStateCommands(cmd, args)?.let { return it }
        e2ePageCommands(cmd, args)?.let { return it }
        e2eNavCommands(cmd, args)?.let { return it }
        e2eKvCommands(cmd, args)?.let { return it }
        e2eDevCommands(cmd, args)?.let { return it }
        e2eActionCommands(appContext, cmd, args)?.let { return it }
        throw CommandFailure("unknown_cmd", "no such command: $cmd")
    }

    /** The commands that reach into the editor: steps, awaits, markers, groups, taps. */
    private suspend fun e2eActionCommands(appContext: Context, cmd: String, args: JSONObject): JSONObject? = when (cmd) {
        // Replies only once the editor really holds focus, so a tester can
        // type straight after it without a settle sleep.
        "focus_block" -> success(E2eEditorCommands.focusBlock(args))

        // Real taps on a block's editor, dispatched into the window from inside
        // the app (the live suite may not use `adb shell input tap`).
        "tap" -> success(E2eTapAndMenuCommands.tap(args))
        "double_tap" -> success(E2eTapAndMenuCommands.doubleTap(args))
        "hold" -> success(E2eTapAndMenuCommands.hold(args))
        "drag" -> success(E2eTapAndMenuCommands.drag(args))
        "receiving_input" -> success(E2eTapAndMenuCommands.receivingInput(args))
        "keyboard_up" -> success(
            JSONObject()
                .put("up", z.zndroid.complex_state.page_input_queue.ReceivingInput.isVisible)
                .put("block", z.zndroid.complex_state.page_input_queue.ReceivingInput.current() ?: JSONObject.NULL)
        )
        "press_menu_button" -> success(E2eTapAndMenuCommands.pressMenuButton(args))
        "clipboard_text" -> success(E2eTapAndMenuCommands.clipboardText(appContext))

        // The action system: one broadcast, many steps, in-app pacing.
        "run_steps" -> success(E2eActionRunner.runSteps(args))
        "await_page_ready" -> success(E2eEditorCommands.awaitPageReady(args))
        "await_block_text" -> success(E2eEditorCommands.awaitBlockText(args))
        "editor_state" -> success(E2eEditorCommands.editorState(args))

        // Markers. These call the same functions the special menu's marker
        // buttons and the marker menu's Copy/Cut/Delete call, so a test drives
        // the app's own entry points rather than a shortcut around them.
        "place_marker" -> success(E2eMarkerCommands.placeMarker(args))
        "clear_markers" -> success(E2eMarkerCommands.clearMarkers(args))
        "marker_action" -> success(E2eMarkerCommands.markerAction(appContext, args))
        // marker_action also takes op "group" (the marker menu's Group button).
        "toggle_group" -> success(E2eGroupCommands.toggleGroup(args))
        "delete_group_at_caret" -> success(E2eGroupCommands.deleteGroupAtCaret(args))
        "group_state" -> success(E2eGroupCommands.groupStateCommand(args))
        "marker_state" -> success(E2eMarkerCommands.markerStateCommand(args))
        "marker_decorations" -> success(E2eMarkerCommands.markerDecorations(args))
        "wikilink_labels" -> success(E2eMarkerCommands.wikilinkLabels(args))
        "link_to_existing_page" -> success(E2eMarkerCommands.linkToExistingPage(args))

        else -> null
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
        internal const val TAG = "E2E"
        internal const val CONTRACT = 2
        private const val OUT_DIR = "e2e_out"

        const val ACTION_E2E = "z.zndroid.debug.E2E"
        const val EXTRA_CMD = "cmd"
        const val EXTRA_REQ = "req"
        const val EXTRA_ARGS_B64 = "args_b64"

        internal val COMMANDS = listOf(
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
            "link_to_existing_page",
            "clipboard_text",
            "page_load_timing",
            "run_dev_check",
            "tap",
            "double_tap",
            "hold",
            "drag",
            "receiving_input",
            "keyboard_up",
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
            "link_to_existing_page",
            "clipboard_text",
            "run_dev_check",
            "tap",
            "double_tap",
            "hold",
            "drag",
            "receiving_input",
            "press_menu_button",
        )
    }
}

/** Codes the tester keys off. `detail` says what actually went wrong. */
class CommandFailure(val code: String, val detail: String) : Exception(detail)