package z.zndroid.markdown_conversion

import android.util.Log
import android.webkit.JavascriptInterface
import android.webkit.ValueCallback
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.ConcurrentHashMap
import kotlin.coroutines.resume

/**
 * The ONLY file that talks to the JS bridge (assets/markdown_web_output/cm_bridge.js
 * loaded by editor_host.html). Calls in: `evaluateJavascript` against
 * `window.cmBridge.*`. Events out: `editor_host.html` forwards the bridge's
 * CustomEvent "cm" into the Kotlin [CmHost] at `window.CmHost.postEvent(detailJson)`.
 * Everything outside this file sees typed Kotlin values, never JSON.
 *
 * Mirror of cqrs_state_synchronization/web_interface/src/markdown_conversion/cm.rs.
 * Kotlin has no `mod` mechanism, so the Rust `cm::*` namespacing is preserved
 * with an `object Cm`; every function name matches the Rust one.
 *
 * Android-only differences vs web (documented in INVENTED_ON_ANDROID.md):
 *  - The host is a WebView per block, not a Leptos <div>. `create` installs the
 *    JS bridge's [CmHost] and can be called before the page has loaded; later
 *    calls queue until the bridge is ready.
 *  - `getText` / `getSelection` are async (`evaluateJavascript` callbacks),
 *    not synchronous returns.
 *  - `getContentHeight` measures the rendered CSS px so the host Compose code
 *    can size the WebView.
 */

private const val TAG = "CmBridge"
const val CM_EDITOR_URL: String = "file:///android_asset/markdown_web_output/editor_host.html"

sealed class CmEvent {
    data class Changes(val changes: List<Change>, val head: Int) : CmEvent()
    data class Key(
        val key: String,
        val anchor: Int,
        val head: Int,
        val docLen: Int,
        val ranges: Int,
    ) : CmEvent()
    data class LinkClick(val command: String, val rest: String) : CmEvent()
    data class Selection(val head: Int) : CmEvent()
}

/** Title info for wikilink widgets. Key in the map = page id. */
data class PageTitle(val title: String, val disabled: Boolean)

/**
 * Everything one block's editor draws about markers: its own badges, and the
 * part of the marker selection that falls inside its text. Present even when
 * both are empty, so a block that already shows a badge can be told to drop it.
 *
 * Mirror of `MarkerOverlay` in cm.rs.
 */
data class MarkerOverlay(
    /** (which marker, UTF-16 position), in this editor's own text. */
    val badges: List<Pair<String, Int>> = emptyList(),
    /** The part of the selection inside this block, UTF-16 offsets. */
    val highlight: Pair<Int, Int>? = null,
)

object Cm {
    private val webViews = ConcurrentHashMap<String, WebView>()
    private val eventHandlers = ConcurrentHashMap<String, (CmEvent) -> Boolean>()
    private val inputHandlers = ConcurrentHashMap<String, (RawInput) -> Unit>()
    private val readyIds = ConcurrentHashMap.newKeySet<String>()
    private val pendingOps = ConcurrentHashMap<String, MutableList<() -> Unit>>()

    /**
     * Create the editor inside [webView]. Must be called before the WebView loads
     * the host page. The caller is responsible for calling [destroy] when the
     * WebView goes away.
     *
     * [onEvent] returns true when a key press should be consumed (forwarded to
     * `preventDefault` on the JS CustomEvent). Non-key events always return false.
     * [onReady] runs after CM6 has been created and is safe for `setText` etc.
     */
    fun create(
        webView: WebView,
        id: String,
        initial: String,
        onEvent: (CmEvent) -> Boolean,
        titles: Map<String, PageTitle> = emptyMap(),
        onReady: (() -> Unit)? = null,
        onInput: ((RawInput) -> Unit)? = null,
    ) {
        webViews[id] = webView
        eventHandlers[id] = onEvent
        if (onInput != null) inputHandlers[id] = onInput
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false
        webView.overScrollMode = WebView.OVER_SCROLL_NEVER
        webView.addJavascriptInterface(CmHost(id, onInput != null), "CmHost")
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                val titlesJson = titlesToJson(titles)
                val js = "cmBridge.createEditor(${jsonQuote(id)}, document.getElementById('host'), " +
                    "${jsonQuote(initial)}, ${jsonQuote(titlesJson)})"
                view?.evaluateJavascript(js) {
                    // This page is its own JS context, so capture has to be turned
                    // on in each one. A key swallowed here is replayed by the
                    // executor later; until this runs, keys go straight into
                    // CodeMirror the way they always did.
                    view.evaluateJavascript("cmBridge.setInputCaptureEnabled(true)", null)
                    synchronized(pendingOps) {
                        readyIds.add(id)
                        pendingOps.remove(id)?.forEach { op -> runCatching { op() } }
                    }
                    runCatching { onReady?.invoke() }
                }
            }
        }
        webView.loadUrl(CM_EDITOR_URL)
    }

    fun isReady(id: String): Boolean = synchronized(pendingOps) { readyIds.contains(id) }

    /**
     * Whether [id] has a WebView at all. A call for an id with no editor is
     * dropped silently (there is nothing to queue it on), so anything that
     * drives a block that was created a moment ago must wait for this first.
     */
    fun hasEditor(id: String): Boolean = webViews.containsKey(id)

    /**
     * Push [text] into CM6 as a minimal change.
     * [onDone] receives CM6's own report of what the push did (JSON: document
     * and selection before and after, or "same" / "no-editor"). That report is
     * TEMPORARY instrumentation for the "helol" echo-race hunt; callers that
     * don't care pass nothing and it is discarded.
     */
    fun setText(id: String, text: String, onDone: (String) -> Unit = {}) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.setText(${jsonQuote(id)}, ${jsonQuote(text)})") { raw ->
                runCatching { onDone(unquoteJsString(raw)) }
            }
        }
    }

    // ---- test-driving hooks --------------------------------------------
    // Used by the Android debug action runner (e2e_android_tests). They make
    // CM6 produce ordinary user transactions, so every downstream path
    // (updateListener -> "changes" -> Kotlin) sees exactly what a real
    // keypress would produce. Release builds still carry them; the entry
    // points that call them live in src/debug.
    //
    // The callbacks fire once the op has actually run, so a runner can await
    // it instead of sleeping.

    /** Insert [text] at the caret, one CM transaction per code point. */
    fun userType(id: String, text: String, onDone: (Int) -> Unit = {}) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.userType(${jsonQuote(id)}, ${jsonQuote(text)})") { raw ->
                runCatching { onDone(raw?.trim()?.toIntOrNull() ?: 0) }
            }
        }
    }

    /** Run [key] through CM6's own keymap chain. [onDone] gets whether it was handled. */
    fun userKey(id: String, key: String, onDone: (Boolean) -> Unit = {}) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.userKey(${jsonQuote(id)}, ${jsonQuote(key)})") { raw ->
                runCatching { onDone(raw?.trim() == "true") }
            }
        }
    }

    /** Replace the whole document through an ordinary user transaction. */
    fun userClear(id: String, onDone: (Boolean) -> Unit = {}) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.userClear(${jsonQuote(id)})") { raw ->
                runCatching { onDone(raw?.trim() == "true") }
            }
        }
    }

    /**
     * How many marker decorations are actually present in [id]'s DOM: badges by
     * number and the highlight span. Mirror of the same hook in editor.js.
     *
     * Web's own tests read these class names straight out of the page. A test
     * that cannot see a DOM (Android's, over a broadcast bus) has no other way
     * to assert that the badge and the highlight were drawn rather than merely
     * computed, so this is the parity hook.
     */
    fun markerDecorationCounts(id: String, onDone: (MarkerDecorationCounts) -> Unit) {
        withReady(id) { webView ->
            webView.evaluateJavascript(
                "JSON.stringify(cmBridge.markerDecorationCounts(${jsonQuote(id)}))",
                ValueCallback { raw ->
                    val parsed = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
                    val inner = (parsed as? String)?.let {
                        runCatching { JSONObject(it) }.getOrNull()
                    }
                    onDone(
                        if (inner == null) MarkerDecorationCounts(0, 0, 0)
                        else MarkerDecorationCounts(
                            badge1 = inner.optInt("badge1", 0),
                            badge2 = inner.optInt("badge2", 0),
                            highlight = inner.optInt("highlight", 0),
                        )
                    )
                }
            )
        }
    }

    /** Whether CM6's editor for [id] currently has DOM focus. */
    fun hasFocus(id: String, onDone: (Boolean) -> Unit) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.hasFocus(${jsonQuote(id)})") { raw ->
                runCatching { onDone(raw?.trim() == "true") }
            }
        }
    }

    fun getText(id: String, cb: (String) -> Unit) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.getText(${jsonQuote(id)})", ValueCallback { raw ->
                val parsed = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
                cb(parsed as? String ?: "")
            })
        }
    }

    fun getSelection(id: String, cb: (Int, Int) -> Unit) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.getSelection(${jsonQuote(id)})", ValueCallback { raw ->
                val arr = runCatching { JSONTokener(raw).nextValue() as? JSONArray }.getOrNull()
                if (arr == null) cb(0, 0)
                else cb(arr.optInt(0, 0), arr.optInt(1, 0))
            })
        }
    }

    fun setSelection(id: String, anchor: Int, head: Int) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.setSelection(${jsonQuote(id)}, $anchor, $head)", null)
        }
    }

    /** edge: "start" or "end". Moves the caret there and focuses the editor. */
    fun focus(id: String, edge: String) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.focus(${jsonQuote(id)}, ${jsonQuote(edge)})", null)
        }
    }

    /** Focuses the editor and leaves the selection where it is. */
    fun focusKeepCaret(id: String) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.focusKeepCaret(${jsonQuote(id)})", null)
        }
    }

    fun setEditable(id: String, editable: Boolean) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.setEditable(${jsonQuote(id)}, $editable)", null)
        }
    }

    fun setPlaceholder(id: String, text: String) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.setPlaceholder(${jsonQuote(id)}, ${jsonQuote(text)})", null)
        }
    }

    fun setTitles(id: String, titles: Map<String, PageTitle>) {
        val json = titlesToJson(titles)
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.setTitles(${jsonQuote(id)}, ${jsonQuote(json)})", null)
        }
    }

    /**
     * Tell one editor which marker badges to draw and which range to highlight.
     * Mirror of `set_markers` in cm.rs.
     *
     * The editor draws them and nothing else: Rust-equivalent ownership of a
     * marker's position is on this side, so an editor never maps a marker
     * through its own changes. A keystroke moves the marker in `PageSession`,
     * the new overlay is pushed down, and the field behind this call is
     * replaced wholesale. Mapping in both places would leave two opinions about
     * where a marker went, which is how a badge ends up one character off.
     */
    fun setMarkers(id: String, overlay: MarkerOverlay) {
        val json = markersToJson(overlay) ?: return
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.setMarkers(${jsonQuote(id)}, ${jsonQuote(json)})", null)
        }
    }

    /**
     * Android-only: measure the rendered content height in CSS px (which equal
     * Compose dp on Android's WebView given the viewport meta in editor_host.html).
     * Used by EditableBlock to size the WebView that hosts the editor.
     */
    fun getContentHeight(id: String, cb: (Float) -> Unit) {
        withReady(id) { webView ->
            webView.evaluateJavascript(
                "(document.getElementById('host')||document.body||document.documentElement).scrollHeight",
                ValueCallback { raw ->
                    val v = raw?.trim()?.toFloatOrNull() ?: 0f
                    cb(v)
                }
            )
        }
    }


    fun destroy(id: String) {
        webViews[id]?.let { webView ->
            runCatching { webView.evaluateJavascript("cmBridge.destroy(${jsonQuote(id)})", null) }
            runCatching { webView.removeJavascriptInterface("CmHost") }
        }
        webViews.remove(id)
        eventHandlers.remove(id)
        inputHandlers.remove(id)
        synchronized(pendingOps) {
            readyIds.remove(id)
            pendingOps.remove(id)
        }
    }

    // ---- page input capture (inert until setInputCaptureEnabled(true)) ----
    // Mirror of the same section in
    // cqrs_state_synchronization/web_interface/src/markdown_conversion/cm.rs.
    //
    // Android difference, and the reason every read below is suspending:
    // [withReady] drops a call for an editor that has no WebView WITHOUT ever
    // invoking its callback. A read that waits for a value therefore has to be
    // able to answer "no answer" instead of waiting forever, so each one here
    // resolves to null (or false) on timeout and logs the editor id.

    /** Turn the window capture phase on or off. Called once, from MainApplication. */
    fun setInputCaptureEnabled(enabled: Boolean) {
        for (webView in webViews.values) {
            webView.post {
                runCatching {
                    webView.evaluateJavascript(
                        "cmBridge.setInputCaptureEnabled($enabled)",
                        null,
                    )
                }
            }
        }
    }

    /** (anchor, head, doc_len, ranges) in one bridge call. UTF-16 offsets. */
    suspend fun getSnapshot(id: String): Snapshot? =
        awaitBridgeValue(id, "cmBridge.getSnapshot(${jsonQuote(id)})") { raw ->
            val arr = runCatching { JSONTokener(raw).nextValue() as? JSONArray }.getOrNull()
                ?: return@awaitBridgeValue null
            Snapshot(
                anchor = arr.optInt(0, 0),
                head = arr.optInt(1, 0),
                docLen = arr.optInt(2, 0),
                ranges = arr.optInt(3, 1),
            )
        }

    /** Insert [text] at the current selection as if typed: the "changes" event fires. */
    fun insertTextAtSelection(id: String, text: String) {
        withReady(id) { webView ->
            webView.evaluateJavascript(
                "cmBridge.insertTextAtSelection(${jsonQuote(id)}, ${jsonQuote(text)})",
                null,
            )
        }
    }

    /** Run CodeMirror's own key handlers for this key. true = something handled it. */
    suspend fun replayKeyToCm(
        id: String,
        key: String,
        shift: Boolean,
        ctrl: Boolean,
        alt: Boolean,
        meta: Boolean,
    ): Boolean =
        awaitBridgeValue(
            id,
            "cmBridge.replayKeyToCm(${jsonQuote(id)}, ${jsonQuote(key)}, " +
                "$shift, $ctrl, $alt, $meta)",
        ) { raw -> raw?.trim() == "true" } ?: false

    /** True while the autocomplete popup is active in this editor. */
    suspend fun completionOpen(id: String): Boolean =
        awaitBridgeValue(id, "cmBridge.completionOpen(${jsonQuote(id)})") { raw ->
            raw?.trim() == "true"
        } ?: false

    /** Suspending form of [hasFocus]. false when the editor never answered. */
    suspend fun hasFocus(id: String): Boolean =
        awaitBridgeValue(id, "cmBridge.hasFocus(${jsonQuote(id)})") { raw ->
            raw?.trim() == "true"
        } ?: false

    /** Suspending form of [getText]. null when the editor never answered. */
    suspend fun getText(id: String): String? =
        awaitBridgeValue(id, "cmBridge.getText(${jsonQuote(id)})") { raw ->
            runCatching { JSONTokener(raw).nextValue() }.getOrNull() as? String ?: ""
        }

    /** Suspending form of [getSelection]. null when the editor never answered. */
    suspend fun getSelection(id: String): Pair<Int, Int>? =
        awaitBridgeValue(id, "cmBridge.getSelection(${jsonQuote(id)})") { raw ->
            val arr = runCatching { JSONTokener(raw).nextValue() as? JSONArray }.getOrNull()
                ?: return@awaitBridgeValue null
            arr.optInt(0, 0) to arr.optInt(1, 0)
        }

    /**
     * Runs one bridge call and waits for its value. null when the editor has no
     * WebView at all, or when nothing comes back within
     * [CM_BRIDGE_READ_TIMEOUT_MS].
     *
     * The bridge functions answer harmlessly before the editor exists (an empty
     * string, a zeroed snapshot, false), so this does not gate on
     * [isReady] — but it does not need to: every caller here waits for the
     * block's `EditorHandle` to be registered first, and registration happens
     * after the editor is created.
     */
    private suspend fun <T> awaitBridgeValue(
        id: String,
        js: String,
        parse: (String?) -> T?,
    ): T? {
        val webView = webViews[id]
        if (webView == null) {
            Log.e(
                TAG,
                "err_msg=no WebView for editor $id, so the read was dropped, " +
                    "method=awaitBridgeValue, file=markdown_conversion/cm.kt",
            )
            return null
        }
        val raw = withTimeoutOrNull(CM_BRIDGE_READ_TIMEOUT_MS) {
            suspendCancellableCoroutine<String?> { continuation ->
                webView.post {
                    runCatching {
                        webView.evaluateJavascript(js) { value ->
                            if (continuation.isActive) continuation.resume(value)
                        }
                    }.onFailure { e ->
                        Log.e(
                            TAG,
                            "err_msg=bridge call failed: ${e.message}, " +
                                "method=awaitBridgeValue, file=markdown_conversion/cm.kt",
                            e,
                        )
                        if (continuation.isActive) continuation.resume(null)
                    }
                }
            }
        }
        if (raw == null) {
            Log.e(
                TAG,
                "err_msg=bridge read for editor $id answered nothing within " +
                    "$CM_BRIDGE_READ_TIMEOUT_MS ms, method=awaitBridgeValue, " +
                    "file=markdown_conversion/cm.kt",
            )
            return null
        }
        return parse(raw)
    }

    private fun withReady(id: String, op: (WebView) -> Unit) {
        val webView = webViews[id] ?: return
        webView.post {
            synchronized(pendingOps) {
                if (readyIds.contains(id)) {
                    runCatching { op(webView) }
                } else {
                    pendingOps.getOrPut(id) { mutableListOf() }.add { runCatching { op(webView) } }
                }
            }
        }
    }

    private fun titlesToJson(titles: Map<String, PageTitle>): String {
        val root = JSONObject()
        for ((k, v) in titles) {
            root.put(k, JSONObject().put("title", v.title).put("disabled", v.disabled))
        }
        return root.toString()
    }

    /**
     * The wire shape `decorations.js` reads back:
     * `{positions: [{option, pos}], highlight: [from, to] | null}`.
     * Null when the payload could not be built, already logged.
     */
    private fun markersToJson(overlay: MarkerOverlay): String? {
        return try {
            val positions = JSONArray()
            for ((option, pos) in overlay.badges) {
                positions.put(JSONObject().put("option", option).put("pos", pos))
            }
            val root = JSONObject().put("positions", positions)
            val highlight = overlay.highlight
            if (highlight == null) {
                root.put("highlight", JSONObject.NULL)
            } else {
                root.put("highlight", JSONArray().put(highlight.first).put(highlight.second))
            }
            root.toString()
        } catch (e: org.json.JSONException) {
            Log.e(
                TAG,
                "err_msg=could not build marker state: ${e.message}, " +
                    "method=markersToJson, file=markdown_conversion/cm.kt",
                e,
            )
            null
        }
    }

    private fun jsonQuote(s: String): String = JSONObject.quote(s)

    /**
     * `evaluateJavascript` hands back a JSON literal. A JS string arrives as
     * `"..."` with escapes; `null` arrives as the text `null`. Undo the outer
     * quoting so callers see the string itself.
     */
    private fun unquoteJsString(raw: String?): String {
        if (raw == null || raw == "null") return ""
        return runCatching { JSONTokener(raw).nextValue() as? String }.getOrNull() ?: raw
    }

    /**
     * One instance per WebView. Dispatches JS-emitted events back to the caller's
     * `onEvent`; returns true for consumed key events so `editor_host.html` can
     * call `preventDefault()` synchronously.
     */
    private class CmHost(private val expectedId: String, private val hasInputHandler: Boolean) {
        /**
         * The `cm_input` half: input_capture.js saw this before CodeMirror did.
         * Returns nothing — capture already decided, and the queue applies the
         * item when its target block is ready. `editor.js` only emits this kind
         * once capture is enabled.
         */
        @JavascriptInterface
        fun postInput(detailJson: String) {
            if (!hasInputHandler) return
            val handler = inputHandlers[expectedId] ?: return
            val raw = parseRawInput(detailJson) ?: return
            try {
                handler(raw)
            } catch (e: Throwable) {
                Log.e(
                    TAG,
                    "err_msg=onInput failed for ${raw::class.simpleName}, " +
                        "method=postInput, file=markdown_conversion/cm.kt",
                    e,
                )
            }
        }

        @JavascriptInterface
        fun postEvent(detailJson: String): Boolean {
            val handler = eventHandlers[expectedId] ?: return false
            val obj = runCatching { JSONObject(detailJson) }.getOrNull() ?: return false
            if (obj.optString("id") != expectedId) return false
            val event: CmEvent = when (obj.optString("kind")) {
                "changes" -> {
                    val arr = obj.optJSONArray("changes") ?: JSONArray()
                    val changes = ArrayList<Change>(arr.length())
                    for (i in 0 until arr.length()) {
                        val c = arr.optJSONObject(i) ?: continue
                        changes.add(Change(c.optInt("from"), c.optInt("to"), c.optString("insert")))
                    }
                    CmEvent.Changes(changes, obj.optInt("head"))
                }
                "key" -> CmEvent.Key(
                    key = obj.optString("key"),
                    anchor = obj.optInt("anchor"),
                    head = obj.optInt("head"),
                    docLen = obj.optInt("docLen"),
                    ranges = obj.optInt("ranges"),
                )
                "link_click" -> CmEvent.LinkClick(
                    command = obj.optString("command"),
                    rest = obj.optString("rest"),
                )
                "selection" -> CmEvent.Selection(obj.optInt("head"))
                else -> return false
            }
            return try {
                handler(event)
            } catch (e: Throwable) {
                Log.e(TAG, "onEvent failed for kind=${obj.optString("kind")}", e)
                false
            }
        }
    }
}


/** How long one bridge read may take before it is reported as "no answer". */
const val CM_BRIDGE_READ_TIMEOUT_MS: Long = 2000

/** How many marker decorations are in one editor's DOM. See [Cm.markerDecorationCounts]. */
data class MarkerDecorationCounts(
    val badge1: Int,
    val badge2: Int,
    val highlight: Int,
)

/** What [Cm.getSnapshot] returns. UTF-16 offsets. */
data class Snapshot(
    val anchor: Int,
    val head: Int,
    val docLen: Int,
    val ranges: Int,
)

/**
 * One piece of raw browser input, parsed from the "cm_input" CustomEvent.
 * Mirror of `RawInput` in cm.rs.
 *
 * `editor_reported_text` is a report FROM the editor: a soft keyboard committed
 * a word and the text is already there. It is not a request to insert anything.
 */
sealed class RawInput {
    data class TypedText(val editorId: String, val text: String) : RawInput()

    data class KeyPress(
        val editorId: String,
        val key: String,
        val shift: Boolean,
        val ctrl: Boolean,
        val alt: Boolean,
        val meta: Boolean,
    ) : RawInput()

    data class PointerDown(val editorId: String) : RawInput()

    data class EditorReportedText(
        val editorId: String,
        val text: String,
        val caret: Int,
    ) : RawInput()
}

/**
 * Parses one `cm_input` detail JSON. Returns null for an unknown kind, and logs
 * it: `editor.js` and this function must not silently disagree about the item
 * set.
 */
fun parseRawInput(detailJson: String): RawInput? {
    val obj = runCatching { JSONObject(detailJson) }.getOrNull()
    if (obj == null) {
        Log.e(
            TAG,
            "err_msg=unparsable cm_input: $detailJson, method=parseRawInput, " +
                "file=markdown_conversion/cm.kt",
        )
        return null
    }
    val id = obj.optString("id")
    if (id.isEmpty()) {
        Log.e(
            TAG,
            "err_msg=cm_input without an id: $detailJson, method=parseRawInput, " +
                "file=markdown_conversion/cm.kt",
        )
        return null
    }
    return when (val kind = obj.optString("kind")) {
        "typed_text" -> RawInput.TypedText(id, obj.optString("text"))
        "key_press" -> RawInput.KeyPress(
            editorId = id,
            key = obj.optString("key"),
            shift = obj.optBoolean("shift", false),
            ctrl = obj.optBoolean("ctrl", false),
            alt = obj.optBoolean("alt", false),
            meta = obj.optBoolean("meta", false),
        )
        "pointer_down" -> RawInput.PointerDown(id)
        "editor_reported_text" -> RawInput.EditorReportedText(
            editorId = id,
            text = obj.optString("text"),
            caret = obj.optInt("caret", 0),
        )
        else -> {
            Log.e(
                TAG,
                "err_msg=cm_input of unknown kind $kind: $detailJson, " +
                    "method=parseRawInput, file=markdown_conversion/cm.kt",
            )
            null
        }
    }
}
