package z.zndroid.markdown_conversion

import android.util.Log
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.ValueCallback
import android.webkit.WebView
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import z.zndroid.complex_state.page_input_queue.ReceivingInput
import z.zndroid.log.PageLoadTiming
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
    private val moveBlockHandlers = ConcurrentHashMap<String, (String?) -> Unit>()
    private val focusedHandlers = ConcurrentHashMap<String, () -> Unit>()
    private val readyHandlers = ConcurrentHashMap<String, () -> Unit>()
    private val groupToggleHandlers = ConcurrentHashMap<String, () -> Unit>()

    /**
     * The page was tapped outside every block. Set by the ViewPage that is on
     * screen; it is what closes the keyboard. Called on Main.
     */
    @Volatile
    var tapOutsideSink: (() -> Unit)? = null

    // The shared host page: ONE WebView holds every block's editor (PageEditorHost).
    private val hostLock = Any()
    private var hostWebView: WebView? = null
    private var hostLoaded = false

    @Volatile
    private var hostDead = false
    private val hostPending = ArrayList<() -> Unit>()
    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * Create block [id]'s box inside the shared host [webView] (PageEditorHost).
     * Queues until the host page has loaded, so it can be called before that. The
     * caller is responsible for calling [destroy] when the block goes away; the
     * WebView itself outlives every block.
     *
     * The box appears in the page straight away. The block's EDITOR is built by
     * the host page's own queue, top to bottom one per frame, and the host reports
     * that with `postCreated`; that is this block's "ready", so [onReady] runs
     * then. Creating the editor here instead would build every editor of a long
     * page before anything could be typed into the top of it.
     *
     * [onMoveBlock] fires when the block is released from the drag bubble, with
     * the id of the block it should land before (null = end of the page);
     * [onFocused] fires when its editor takes DOM focus. Both arrive on the JS
     * bridge thread. [isTitle] tells the host page whether this is the title: the
     * title gets no handle at all and a bigger font.
     *
     * A pointer going down in the block is not a callback: it makes the block the
     * one the keyboard receives for (see [ReceivingInput]).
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
        onMoveBlock: ((String?) -> Unit)? = null,
        onFocused: (() -> Unit)? = null,
        onToggleGroup: (() -> Unit)? = null,
        isTitle: Boolean = false,
        rowKind: String = "text",
    ) {
        webViews[id] = webView
        eventHandlers[id] = onEvent
        if (onInput != null) inputHandlers[id] = onInput
        if (onMoveBlock != null) moveBlockHandlers[id] = onMoveBlock
        if (onFocused != null) focusedHandlers[id] = onFocused
        if (onReady != null) readyHandlers[id] = onReady
        if (onToggleGroup != null) groupToggleHandlers[id] = onToggleGroup
        PageLoadTiming.mark("first_cm_create_called")
        PageLoadTiming.update("last_cm_create_called")
        whenHostLoaded {
            if (webViews.containsKey(id)) {
                val titlesJson = titlesToJson(titles)
                val js = "zkHost.createBlock(${jsonQuote(id)}, ${jsonQuote(initial)}, " +
                    "${jsonQuote(titlesJson)}, $isTitle, ${jsonQuote(rowKind)})"
                PageLoadTiming.mark("first_js_issued")
                PageLoadTiming.update("last_js_issued")
                // This makes the block's BOX and puts it in its place. Its editor
                // is built by the host page's queue in list order; the host reports
                // that with postCreated, and that is this block's "ready".
                // A group_end row is a non-editable edge: its box is made, no
                // editor is ever built, and postCreated never comes for it.
                webView.evaluateJavascript(js, null)
            }
        }
    }

    fun isReady(id: String): Boolean = synchronized(pendingOps) { readyIds.contains(id) }

    // ---- the shared host page ---------------------------------------------

    /**
     * Configure [webView] as the one editor host and start loading
     * `editor_host.html` into it. Called once by PageEditorHost, on Main. Nothing
     * else sets up a WebView: blocks are added to this one with [create].
     */
    fun attachHost(webView: WebView) {
        synchronized(hostLock) {
            hostWebView = webView
            hostLoaded = false
            hostDead = false
            hostPending.clear()
        }
        webView.settings.javaScriptEnabled = true
        webView.settings.domStorageEnabled = true
        webView.setBackgroundColor(android.graphics.Color.TRANSPARENT)
        webView.isVerticalScrollBarEnabled = false
        webView.isHorizontalScrollBarEnabled = false
        webView.overScrollMode = WebView.OVER_SCROLL_NEVER
        webView.addJavascriptInterface(CmHost(), "CmHost")
        // Without this, anything the host page's JS logs — including an
        // uncaught exception, which leaves the page blank — is invisible on a
        // device. `onConsoleMessage` is the only way it reaches logcat.
        webView.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(message: ConsoleMessage): Boolean {
                Log.i(
                    TAG,
                    "console ${message.messageLevel()}: ${message.message()} " +
                        "(${message.sourceId()}:${message.lineNumber()})",
                )
                return true
            }
        }
        webView.webViewClient = object : WebViewClient() {
            override fun onPageFinished(view: WebView?, url: String?) {
                super.onPageFinished(view, url)
                // One JS context for the whole page, so capture is turned on once.
                // A key swallowed by it is replayed by the executor later.
                view?.evaluateJavascript("cmBridge.setInputCaptureEnabled(true)", null)
                val ops = synchronized(hostLock) {
                    hostLoaded = true
                    val copy = hostPending.toList()
                    hostPending.clear()
                    copy
                }
                for (op in ops) runCatching { op() }
            }

            override fun onRenderProcessGone(
                view: WebView?,
                detail: RenderProcessGoneDetail?,
            ): Boolean {
                // Returning true keeps the app alive. Every editor in the page is
                // gone with it; PageEditorHost builds a new host on the next open.
                Log.e(
                    TAG,
                    "err_msg=the editor host's render process is gone (crashed=" +
                        "${detail?.didCrash()}), method=onRenderProcessGone, " +
                        "file=markdown_conversion/cm.kt",
                )
                hostDead = true
                return true
            }
        }
        webView.loadUrl(CM_EDITOR_URL)
    }

    fun hostIsDead(): Boolean = hostDead

    /** Runs [op] on the calling thread once the host page has loaded; call on Main. */
    private fun whenHostLoaded(op: () -> Unit) {
        val runNow = synchronized(hostLock) {
            if (hostLoaded) {
                true
            } else {
                hostPending.add(op)
                false
            }
        }
        if (runNow) op()
    }

    /** One call into the host page's `zkHost`, from any thread. */
    private fun hostCall(js: String) {
        val webView = hostWebView ?: return
        val go = { whenHostLoaded { webView.evaluateJavascript(js, null) } }
        if (Looper.myLooper() == Looper.getMainLooper()) go() else mainHandler.post { go() }
    }

    fun scrollBlockIntoView(id: String) {
        hostCall("zkHost.scrollBlockIntoView(${jsonQuote(id)})")
    }

    /**
     * Whether the host page draws each block's `::` handle. Off by default; the
     * special menu's "drag handles" row toggles it. The host WebView outlives
     * every page, so a new page has to push its own value instead of relying on
     * the page loading with handles off.
     */
    fun setShowHandles(show: Boolean) {
        hostCall("zkHost.setShowHandles($show)")
    }

    /**
     * How the host page draws the group rows this page has: which blocks are
     * hidden inside a collapsed group, which are indented as children, and what
     * a group_start's toggle button says. Derived from the rows' meta on every
     * change, so a remote hide toggle moves the button text too.
     */
    fun setGroupFlags(visuals: Map<String, z.zndroid.editor.GroupRowVisual>) {
        val root = JSONObject()
        try {
            for ((id, v) in visuals) {
                val o = JSONObject()
                o.put("hidden", v.hidden)
                o.put("inGroup", v.inGroup)
                if (v.toggleLabel == null) o.put("toggleLabel", JSONObject.NULL)
                else o.put("toggleLabel", v.toggleLabel)
                root.put(id, o)
            }
        } catch (e: org.json.JSONException) {
            Log.e(
                TAG,
                "err_msg=could not build group flags: ${e.message}, " +
                    "method=setGroupFlags, file=markdown_conversion/cm.kt",
                e,
            )
            return
        }
        hostCall("zkHost.setGroupFlags(${jsonQuote(root.toString())})")
    }

    /**
     * The page's block order, top to bottom. The host page lays blocks out in
     * normal document flow, so this is what puts them in page order; a block that
     * arrives before its place is named stays at the end until it is.
     */
    fun setOrder(ids: List<String>) {
        if (ids.isEmpty()) return
        val arr = JSONArray()
        for (id in ids) arr.put(id)
        hostCall("zkHost.setOrder($arr)")
    }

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

    /**
     * The text drawn inside [id]'s `.cm-wikilink` spans, in DOM order.
     * Read-only parity hook for the e2e suite: a `[[PageNav|id]]` link is
     * supposed to show the page's title, so the label is the thing to assert.
     */
    fun wikilinkLabels(id: String, onDone: (List<String>) -> Unit) {
        withReady(id) { webView ->
            webView.evaluateJavascript(
                "JSON.stringify(cmBridge.wikilinkLabels(${jsonQuote(id)}))",
                ValueCallback { raw ->
                    val parsed = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
                    val inner = (parsed as? String)?.let {
                        runCatching { JSONArray(it) }.getOrNull()
                    }
                    val out = mutableListOf<String>()
                    if (inner != null) {
                        for (i in 0 until inner.length()) out.add(inner.optString(i, ""))
                    }
                    onDone(out)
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

    fun destroy(id: String) {
        webViews[id]?.let { webView ->
            // The WebView is shared, so only this block's box and editor go.
            runCatching { webView.evaluateJavascript("zkHost.destroyBlock(${jsonQuote(id)})", null) }
        }
        webViews.remove(id)
        eventHandlers.remove(id)
        inputHandlers.remove(id)
        moveBlockHandlers.remove(id)
        focusedHandlers.remove(id)
        readyHandlers.remove(id)
        groupToggleHandlers.remove(id)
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
        for (webView in webViews.values.toSet()) {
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

    /**
     * Everything a key decision needs from ONE evaluation in the page: selection,
     * document length, range count, completion state and the text. Null when the
     * editor never answered. Deciding a key from several separate reads lets
     * native input land between them.
     */
    suspend fun getFullSnapshot(id: String): FullSnapshot? =
        awaitBridgeValue(id, "cmBridge.getFullSnapshot(${jsonQuote(id)})") { raw ->
            val arr = runCatching { JSONTokener(raw).nextValue() as? JSONArray }.getOrNull()
                ?: return@awaitBridgeValue null
            FullSnapshot(
                anchor = arr.optInt(0, 0),
                head = arr.optInt(1, 0),
                docLen = arr.optInt(2, 0),
                ranges = arr.optInt(3, 1),
                completionOpen = arr.optBoolean(4, false),
                text = arr.optString(5, ""),
            )
        }

    /**
     * Place the caret in one JS turn, computing the offset from the document as
     * it is then. [kind] is "start", "end" or "at" ([at] is only read for "at").
     * Null when the editor never answered.
     */
    suspend fun placeCaret(id: String, kind: String, at: Int): CaretPlacement? =
        awaitBridgeValue(
            id,
            "cmBridge.placeCaret(${jsonQuote(id)}, ${jsonQuote(kind)}, $at)",
        ) { raw ->
            val arr = runCatching { JSONTokener(raw).nextValue() as? JSONArray }.getOrNull()
                ?: return@awaitBridgeValue null
            CaretPlacement(
                pos = arr.optInt(0, 0),
                anchor = arr.optInt(1, 0),
                head = arr.optInt(2, 0),
                docLen = arr.optInt(3, 0),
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
    private class CmHost {
        /**
         * A block's editor was just built by the host page's JS, which builds
         * them top to bottom, one per frame, from its own queue.
         *
         * This is that block's "ready": nothing can be typed into it before, so
         * the queued ops and the editor handle wait for this instead of for the
         * call that made the box.
         *
         * Arrives on the JS bridge thread; what it runs is Compose and queue
         * work, so it hops to Main first.
         */
        @JavascriptInterface
        fun postCreated(blockId: String) {
            PageLoadTiming.mark("first_js_created")
            PageLoadTiming.update("last_js_created")
            mainHandler.post {
                if (!webViews.containsKey(blockId)) {
                    // Expected, not a bug: a block can be built in the page a
                    // moment before it is destroyed (page close, an undo of a
                    // split), and this callback is already on its way to Main.
                    Log.i(
                        TAG,
                        "block $blockId reported an editor after it was destroyed; " +
                            "nothing to run, method=postCreated, " +
                            "file=markdown_conversion/cm.kt",
                    )
                    return@post
                }
                synchronized(pendingOps) {
                    readyIds.add(blockId)
                    pendingOps.remove(blockId)?.forEach { op -> runCatching { op() } }
                }

                PageLoadTiming.mark("first_editor_callback")
                PageLoadTiming.update("last_editor_callback")
                val handler = readyHandlers.remove(blockId)
                if (handler == null) {
                    Log.e(
                        TAG,
                        "err_msg=block $blockId reported an editor but has no onReady " +
                            "handler, so nothing was registered for it, method=postCreated, " +
                            "file=markdown_conversion/cm.kt",
                    )
                } else {
                    runCatching { handler() }
                }
            }
        }

        /**
         * The `cm_input` half: input_capture.js saw this before CodeMirror did.
         * Returns nothing — capture already decided, and the queue applies the
         * item when its target block is ready. `editor.js` only emits this kind
         * once capture is enabled.
         */
        @JavascriptInterface
        fun postInput(detailJson: String) {
            val raw = parseRawInput(detailJson) ?: return
            val handler = inputHandlers[rawEditorId(raw)] ?: return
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
            val obj = runCatching { JSONObject(detailJson) }.getOrNull() ?: return false
            val id = obj.optString("id")
            // One host page serves every block, so the id inside the detail is the
            // only thing that says which block an event belongs to.
            when (obj.optString("kind")) {
                "move_block" -> {
                    // `before` is the block this one lands ahead of, or JSON null
                    // for the end of the page. The move itself is applied by the
                    // page's session; the host DOM follows through setOrder.
                    val before = if (obj.isNull("before")) null else obj.optString("before")
                    moveBlockHandlers[id]?.invoke(before)
                    return false
                }
                "focused" -> {
                    focusedHandlers[id]?.invoke()
                    return false
                }
                "group_toggle" -> {
                    // The group header's hide/show button was tapped.
                    groupToggleHandlers[id]?.invoke()
                    return false
                }
                "tap" -> {
                    // Tapping a block is what says the keyboard is receiving for
                    // it. Nothing else decides that; see ReceivingInput.
                    ReceivingInput.turnOn(id)
                    return false
                }
                "tap_outside" -> {
                    ReceivingInput.turnOff()
                    val sink = tapOutsideSink
                    if (sink != null) mainHandler.post { sink() }
                    return false
                }
            }
            val handler = eventHandlers[id] ?: return false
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


private fun rawEditorId(raw: RawInput): String = when (raw) {
    is RawInput.TypedText -> raw.editorId
    is RawInput.KeyPress -> raw.editorId
    is RawInput.PointerDown -> raw.editorId
    is RawInput.EditorReportedText -> raw.editorId
}

/** How long one bridge read may take before it is reported as "no answer". */
const val CM_BRIDGE_READ_TIMEOUT_MS: Long = 2000

/** How many marker decorations are in one editor's DOM. See [Cm.markerDecorationCounts]. */
data class MarkerDecorationCounts(
    val badge1: Int,
    val badge2: Int,
    val highlight: Int,
)

/** What [Cm.getFullSnapshot] returns: one atomic read. UTF-16 offsets. */
data class FullSnapshot(
    val anchor: Int,
    val head: Int,
    val docLen: Int,
    val ranges: Int,
    val completionOpen: Boolean,
    val text: String,
)

/** What [Cm.placeCaret] returns: where the caret was put and what CM reports after. */
data class CaretPlacement(
    val pos: Int,
    val anchor: Int,
    val head: Int,
    val docLen: Int,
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
