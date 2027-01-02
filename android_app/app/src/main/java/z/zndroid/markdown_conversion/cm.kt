package z.zndroid.markdown_conversion

import android.util.Log
import android.os.Handler
import android.os.Looper
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebView
import android.webkit.ConsoleMessage
import android.webkit.WebChromeClient
import android.webkit.WebViewClient
import z.zndroid.complex_state.page_input_queue.ReceivingInput
import z.zndroid.log.PageLoadTiming
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.util.concurrent.ConcurrentHashMap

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

internal const val TAG = "CmBridge"

object Cm {
    internal val webViews = ConcurrentHashMap<String, WebView>()
    internal val eventHandlers = ConcurrentHashMap<String, (CmEvent) -> Boolean>()
    internal val inputHandlers = ConcurrentHashMap<String, (RawInput) -> Unit>()
    internal val readyIds = ConcurrentHashMap.newKeySet<String>()
    internal val pendingOps = ConcurrentHashMap<String, MutableList<() -> Unit>>()
    internal val moveBlockHandlers = ConcurrentHashMap<String, (String?) -> Unit>()
    internal val focusedHandlers = ConcurrentHashMap<String, () -> Unit>()
    internal val readyHandlers = ConcurrentHashMap<String, () -> Unit>()
    internal val groupToggleHandlers = ConcurrentHashMap<String, () -> Unit>()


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
                // No browser key capture on Android: keys reach the queue from
                // the in-app keyboard (Keybutton.kt), never from the WebView.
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
     * The UTF-16 offset at a viewport point (client px), by asking CodeMirror's
     * `posAtCoords`. Null when the editor never answered or the point is not in
     * the document.
     */
    suspend fun posAtCoords(id: String, x: Float, y: Float): Int? =
        CmBridgeReadsThatSuspendForAnAnswer.posAtCoords(id, x, y)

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
     * Tell the page a block was pointed at, the way DOM focus used to: the
     * "focused block" the special menu's markers and links use. Called on a tap
     * (cm.kt's tap handler) and by the e2e focus_block command.
     */
    fun markFocused(id: String) {
        focusedHandlers[id]?.invoke()
    }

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
    // Implementations live in cm_bridge_test_driving_hooks.kt
    // (CmBridgeTestDrivingHooks); these forward one line each so callers and
    // the debug action runner keep the same surface.

    /** Insert [text] at the caret, one CM transaction per code point. */
    fun userType(id: String, text: String, onDone: (Int) -> Unit = {}) =
        CmBridgeTestDrivingHooks.userType(id, text, onDone)

    /** Run [key] through CM6's own keymap chain. [onDone] gets whether it was handled. */
    fun userKey(id: String, key: String, onDone: (Boolean) -> Unit = {}) =
        CmBridgeTestDrivingHooks.userKey(id, key, onDone)

    /** Replace the whole document through an ordinary user transaction. */
    fun userClear(id: String, onDone: (Boolean) -> Unit = {}) =
        CmBridgeTestDrivingHooks.userClear(id, onDone)

    /**
     * How many marker decorations are actually present in [id]'s DOM: badges by
     * number and the highlight span. Mirror of the same hook in editor.js.
     */
    fun markerDecorationCounts(id: String, onDone: (MarkerDecorationCounts) -> Unit) =
        CmBridgeTestDrivingHooks.markerDecorationCounts(id, onDone)

    /**
     * The text drawn inside [id]'s `.cm-wikilink` spans, in DOM order.
     */
    fun wikilinkLabels(id: String, onDone: (List<String>) -> Unit) =
        CmBridgeTestDrivingHooks.wikilinkLabels(id, onDone)

    /** Whether CM6's editor for [id] currently has DOM focus. */
    fun hasFocus(id: String, onDone: (Boolean) -> Unit) =
        CmBridgeTestDrivingHooks.hasFocus(id, onDone)

    fun getText(id: String, cb: (String) -> Unit) =
        CmBridgeTestDrivingHooks.getText(id, cb)

    fun getSelection(id: String, cb: (Int, Int) -> Unit) =
        CmBridgeTestDrivingHooks.getSelection(id, cb)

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

    /** Android-only: draw (or stop drawing) the app-owned caret in this editor. */
    fun setAppOwnedInput(id: String, on: Boolean) {
        withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.setAppOwnedInput(${jsonQuote(id)}, $on)", null)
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
    suspend fun getSnapshot(id: String): Snapshot? = CmBridgeReadsThatSuspendForAnAnswer.getSnapshot(id)

    /**
     * Everything a key decision needs from ONE evaluation in the page: selection,
     * document length, range count, completion state and the text. Null when the
     * editor never answered. Deciding a key from several separate reads lets
     * native input land between them.
     */
    suspend fun getFullSnapshot(id: String): FullSnapshot? =
        CmBridgeReadsThatSuspendForAnAnswer.getFullSnapshot(id)

    /**
     * Place the caret in one JS turn, computing the offset from the document as
     * it is then. [kind] is "start", "end" or "at" ([at] is only read for "at").
     * Null when the editor never answered.
     */
    suspend fun placeCaret(id: String, kind: String, at: Int): CaretPlacement? =
        CmBridgeReadsThatSuspendForAnAnswer.placeCaret(id, kind, at)

    /** Insert [text] at the current selection as if typed: the "changes" event fires. */
    fun insertTextAtSelection(id: String, text: String) {
        withReady(id) { webView ->
            webView.evaluateJavascript(
                "cmBridge.insertTextAtSelection(${jsonQuote(id)}, ${jsonQuote(text)})",
                null,
            )
        }
    }

    /** Replace range [from]..[to] with [text] as if typed: the "changes" event fires. */
    fun replaceRange(id: String, from: Int, to: Int, text: String) {
        withReady(id) { webView ->
            webView.evaluateJavascript(
                "cmBridge.setSelection(${jsonQuote(id)}, $from, $to); " +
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
    ): Boolean = CmBridgeReadsThatSuspendForAnAnswer.replayKeyToCm(id, key, shift, ctrl, alt, meta)

    /** True while the autocomplete popup is active in this editor. */
    suspend fun completionOpen(id: String): Boolean =
        CmBridgeReadsThatSuspendForAnAnswer.completionOpen(id)

    /** Suspending form of [hasFocus]. false when the editor never answered. */
    suspend fun hasFocus(id: String): Boolean = CmBridgeReadsThatSuspendForAnAnswer.hasFocus(id)

    /** Suspending form of [getText]. null when the editor never answered. */
    suspend fun getText(id: String): String? = CmBridgeReadsThatSuspendForAnAnswer.getText(id)

    /** Suspending form of [getSelection]. null when the editor never answered. */
    suspend fun getSelection(id: String): Pair<Int, Int>? =
        CmBridgeReadsThatSuspendForAnAnswer.getSelection(id)

    internal fun withReady(id: String, op: (WebView) -> Unit) {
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

    internal fun jsonQuote(s: String): String = JSONObject.quote(s)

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
            // Both returns below are silent drops otherwise: the input was
            // captured and claimed in the page, so losing it here loses a key.
            val raw = parseRawInput(detailJson)
            if (raw == null) return // parseRawInput logged the err_msg
            val editorId = rawEditorId(raw)
            val handler = inputHandlers[editorId]
            if (handler == null) {
                Log.e(
                    TAG,
                    "err_msg=captured ${raw::class.simpleName} for editor $editorId has no " +
                        "input handler, so it was dropped, method=postInput, " +
                        "file=markdown_conversion/cm.kt",
                )
                return
            }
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
                    // A CLICK on a block (editor_host.html's click classifier: short,
                    // no movement, after the double-tap window). It is ONE queue item
                    // carrying the tapped offset; the app caret and the keyboard
                    // toggle happen here, at the tap, not when the item comes up.
                    // The editor is never DOM-focused any more, so this is what
                    // makes the block the "focused" one (special menu, markers).
                    focusedHandlers[id]?.invoke()
                    val offset = obj.optInt("offset", -1)
                    ReceivingInput.turnOn(id)
                    z.zndroid.complex_state.page_input_queue.SelectionPopup.hide()
                    if (offset >= 0) {
                        val caller = z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle()
                        if (caller == null) {
                            Log.e(
                                TAG,
                                "err_msg=page input queue is not running, so the tap on block " +
                                    "$id did not place a caret, method=postEvent, " +
                                    "file=markdown_conversion/cm.kt",
                            )
                        } else {
                            caller.pushUserPointedAtEditor(
                                id,
                                z.zndroid.complex_state.page_input_queue.CaretPlace.At(offset),
                            )
                        }
                    }
                    return false
                }
                "tap_outside" -> {
                    ReceivingInput.turnOff()
                    return false
                }
                "long_press" -> {
                    // A held finger on a word: the page already set the word as
                    // the selection; the app's selection popup follows it here.
                    val from = obj.optInt("from", 0)
                    val to = obj.optInt("to", 0)
                    if (to > from) {
                        z.zndroid.complex_state.page_input_queue.SelectionPopup.show(id, from, to)
                        // With the keyboard up, typing moves to this block and the
                        // actions are in its strip. Closed, it stays closed and
                        // ViewPage floats them over the page.
                        if (ReceivingInput.isVisible) ReceivingInput.turnOn(id)
                        val caller = z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle()
                        if (caller == null) {
                            Log.e(TAG, "err_msg=page input queue is not running, so typing did not move to block $id, method=postEvent, file=markdown_conversion/cm.kt")
                        } else {
                            caller.pushUserPointedAtSelection(id, from, to)
                        }
                    }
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


