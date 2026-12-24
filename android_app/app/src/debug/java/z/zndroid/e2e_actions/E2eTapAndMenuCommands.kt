package z.zndroid.e2e_actions

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import android.view.View
import android.webkit.WebView
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import z.zndroid.CommandFailure
import z.zndroid.E2eActionRunner
import z.zndroid.E2eSpecialMenuBridge
import z.zndroid.markdown_conversion.Cm
import z.zndroid.editor.E2eEditorRegistry
import kotlin.coroutines.resume

/**
 * Debug-only. The e2e commands that send real touches: tap, double_tap,
 * press_menu_button, and clipboard_text (the read-back a tap test asserts
 * with). Touches are dispatched into the window from inside the app, the way
 * a finger's are, because the live suite may not use `adb shell input tap`.
 */
object E2eTapAndMenuCommands {

    // ---- tap / double_tap ------------------------------------------------

    /** One real tap on a block's editor, at `fraction` along its text (0..1). */
    suspend fun tap(args: JSONObject): JSONObject =
        tapAt(args, taps = 1, gapMs = 0L)

    /** Two real taps on a block's editor, `gap_ms` apart, at `fraction` along its text. */
    suspend fun doubleTap(args: JSONObject): JSONObject =
        tapAt(args, taps = 2, gapMs = args.optLong("gap_ms", 80L))

    // ---- press_menu_button -----------------------------------------------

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
        val budgetMs = args.optLong("timeout_ms", E2eActionRunner.STEP_TIMEOUT_MS)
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

    // ---- hold / drag -----------------------------------------------------

    /** A finger goes down on the block, stays put for hold_ms, lifts. Not a click. */
    suspend fun hold(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "hold needs block_id")
        val webView = E2eEditorRegistry.find(blockId)
            ?: throw CommandFailure("editor_not_open", "block $blockId has no live editor; is its page open?")
        val fraction = args.optDouble("fraction", 0.6).coerceIn(0.0, 1.0)
        val holdMs = args.optLong("hold_ms", 800L).coerceIn(100L, 5000L)
        val (x, y) = windowPoint(webView, fraction, blockId)
        withContext(Dispatchers.Main) {
            val root = webView.rootView
            val t0 = SystemClock.uptimeMillis()
            dispatchTouch(root, t0, t0, MotionEvent.ACTION_DOWN, x, y)
            waitUntilUptime(t0 + holdMs)
            dispatchTouch(root, t0, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y)
            delay(500)
        }
        return JSONObject().put("x", x.toDouble()).put("y", y.toDouble()).put("hold_ms", holdMs)
    }

    /** A finger goes down on the block, slides dy pixels (negative = up, scrolls the page down), lifts. Not a click. */
    suspend fun drag(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) throw CommandFailure("bad_args", "drag needs block_id")
        val webView = E2eEditorRegistry.find(blockId)
            ?: throw CommandFailure("editor_not_open", "block $blockId has no live editor; is its page open?")
        val fraction = args.optDouble("fraction", 0.6).coerceIn(0.0, 1.0)
        val dy = args.optDouble("dy", -500.0).toFloat()
        val durationMs = args.optLong("duration_ms", 600L).coerceIn(50L, 5000L)
        val steps = args.optInt("steps", 12).coerceIn(1, 100)
        val (x, y) = windowPoint(webView, fraction, blockId)
        withContext(Dispatchers.Main) {
            val root = webView.rootView
            val t0 = SystemClock.uptimeMillis()
            dispatchTouch(root, t0, t0, MotionEvent.ACTION_DOWN, x, y)
            for (i in 1..steps) {
                waitUntilUptime(t0 + durationMs * i / steps)
                dispatchTouch(
                    root, t0, SystemClock.uptimeMillis(), MotionEvent.ACTION_MOVE,
                    x, y + dy * i / steps
                )
            }
            dispatchTouch(root, t0, SystemClock.uptimeMillis(), MotionEvent.ACTION_UP, x, y + dy)
            delay(500)
        }
        return JSONObject().put("x", x.toDouble()).put("y", y.toDouble()).put("dy", dy.toDouble())
    }

    // ---- receiving_input (test hook) -------------------------------------

    /** Test hook: turn the keyboard gate off, or on for block_id. */
    suspend fun receivingInput(args: JSONObject): JSONObject {
        val blockId = args.optString("block_id", "")
        if (blockId.isEmpty()) {
            z.zndroid.complex_state.page_input_queue.ReceivingInput.turnOff()
        } else {
            z.zndroid.complex_state.page_input_queue.ReceivingInput.turnOn(blockId)
        }
        delay(300)
        return JSONObject().put("receiving", z.zndroid.complex_state.page_input_queue.ReceivingInput.current() ?: JSONObject.NULL)
    }

    // ---- clipboard_text --------------------------------------------------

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

    // ---- tap internals ---------------------------------------------------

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
            // A single tap is reported by the click classifier DOUBLE_TAP_WINDOW_MS
            // (300 ms) after lift, then queued as a caret item; the double tap
            // reports nothing. Wait past the window, then for the queue on a single
            // tap so the selection read sees the tap's caret.
            delay(if (taps > 1) 400 else 450)
        }
        if (taps == 1) {
            E2eActionRunner.awaitQueueDrained(blockId, E2eActionRunner.STEP_TIMEOUT_MS)
        }
        val selection = E2eActionRunner.awaitJs<Pair<Int, Int>>(E2eActionRunner.JS_CALL_TIMEOUT_MS) { cb ->
            Cm.getSelection(blockId) { anchor, head -> cb(anchor to head) }
        }
        val selJson = if (selection == null) JSONObject.NULL else JSONArray().put(selection.first).put(selection.second)
        return JSONObject()
            .put("x", tapX.toDouble())
            .put("y", tapY.toDouble())
            .put("selection", selJson)
    }

    /** Window-pixel point at `fraction` along the block's editor text. */
    private suspend fun windowPoint(webView: WebView, fraction: Double, blockId: String): Pair<Float, Float> {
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
        var px = 0f
        var py = 0f
        withContext(Dispatchers.Main) {
            val root = webView.rootView
            val locWeb = IntArray(2)
            webView.getLocationInWindow(locWeb)
            val locRoot = IntArray(2)
            root.getLocationInWindow(locRoot)
            px = (locWeb[0] - locRoot[0]) + (cssX * dpr).toFloat()
            py = (locWeb[1] - locRoot[1]) + (cssY * dpr).toFloat()
        }
        return px to py
    }

    private suspend fun evalJs(webView: WebView, script: String): String? =
        withTimeoutOrNull(E2eActionRunner.JS_CALL_TIMEOUT_MS) {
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
}
