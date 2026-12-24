package z.zndroid.markdown_conversion

import android.util.Log
import android.webkit.WebView
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONTokener
import kotlin.coroutines.resume

/**
 * The suspending reads of [Cm] (page input capture, inert until
 * `Cm.setInputCaptureEnabled(true)`), moved out of `cm.kt` so the bridge
 * facade stays readable. `Cm`'s public functions of the same names delegate
 * here; every caller still goes through `Cm`.
 *
 * Mirror of the same section in
 * cqrs_state_synchronization/web_interface/src/markdown_conversion/cm.rs.
 *
 * Android difference from web, and the reason every read here is suspending:
 * [Cm.withReady] drops a call for an editor that has no WebView WITHOUT ever
 * invoking its callback. A read that waits for a value therefore has to be
 * able to answer "no answer" instead of waiting forever, so each one here
 * resolves to null (or false) on timeout and logs the editor id.
 */
internal object CmBridgeReadsThatSuspendForAnAnswer {

    /** (anchor, head, doc_len, ranges) in one bridge call. UTF-16 offsets. */
    suspend fun getSnapshot(id: String): Snapshot? =
        awaitBridgeValue(id, "cmBridge.getSnapshot(${Cm.jsonQuote(id)})") { raw ->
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
        awaitBridgeValue(id, "cmBridge.getFullSnapshot(${Cm.jsonQuote(id)})") { raw ->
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
            "cmBridge.placeCaret(${Cm.jsonQuote(id)}, ${Cm.jsonQuote(kind)}, $at)",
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
            "cmBridge.replayKeyToCm(${Cm.jsonQuote(id)}, ${Cm.jsonQuote(key)}, " +
                "$shift, $ctrl, $alt, $meta)",
        ) { raw -> raw?.trim() == "true" } ?: false

    /** True while the autocomplete popup is active in this editor. */
    suspend fun completionOpen(id: String): Boolean =
        awaitBridgeValue(id, "cmBridge.completionOpen(${Cm.jsonQuote(id)})") { raw ->
            raw?.trim() == "true"
        } ?: false

    /** Suspending form of [Cm.hasFocus]. false when the editor never answered. */
    suspend fun hasFocus(id: String): Boolean =
        awaitBridgeValue(id, "cmBridge.hasFocus(${Cm.jsonQuote(id)})") { raw ->
            raw?.trim() == "true"
        } ?: false

    /** Suspending form of [Cm.getText]. null when the editor never answered. */
    suspend fun getText(id: String): String? =
        awaitBridgeValue(id, "cmBridge.getText(${Cm.jsonQuote(id)})") { raw ->
            runCatching { JSONTokener(raw).nextValue() }.getOrNull() as? String ?: ""
        }

    /** Suspending form of [Cm.getSelection]. null when the editor never answered. */
    suspend fun getSelection(id: String): Pair<Int, Int>? =
        awaitBridgeValue(id, "cmBridge.getSelection(${Cm.jsonQuote(id)})") { raw ->
            val arr = runCatching { JSONTokener(raw).nextValue() as? JSONArray }.getOrNull()
                ?: return@awaitBridgeValue null
            arr.optInt(0, 0) to arr.optInt(1, 0)
        }

    /**
     * The UTF-16 offset at a viewport point (client px). Null when the editor
     * never answered or the point is outside the document.
     */
    suspend fun posAtCoords(id: String, x: Float, y: Float): Int? =
        awaitBridgeValue(id, "cmBridge.posAtCoords(${Cm.jsonQuote(id)}, $x, $y)") { raw ->
            val n = raw?.trim()?.toIntOrNull() ?: return@awaitBridgeValue null
            if (n < 0) null else n
        }


    /**
     * Runs one bridge call and waits for its value. null when the editor has no
     * WebView at all, or when nothing comes back within
     * [CM_BRIDGE_READ_TIMEOUT_MS].
     *
     * The bridge functions answer harmlessly before the editor exists (an empty
     * string, a zeroed snapshot, false), so this does not gate on
     * [Cm.isReady] — but it does not need to: every caller here waits for the
     * block's `EditorHandle` to be registered first, and registration happens
     * after the editor is created.
     */
    private suspend fun <T> awaitBridgeValue(
        id: String,
        js: String,
        parse: (String?) -> T?,
    ): T? {
        val webView: WebView? = Cm.webViews[id]
        if (webView == null) {
            Log.e(
                TAG,
                "err_msg=no WebView for editor $id, so the read was dropped, " +
                    "method=awaitBridgeValue, " +
                    "file=markdown_conversion/cm_bridge_reads_that_suspend_for_an_answer.kt",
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
                                "method=awaitBridgeValue, " +
                                "file=markdown_conversion/cm_bridge_reads_that_suspend_for_an_answer.kt",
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
                    "file=markdown_conversion/cm_bridge_reads_that_suspend_for_an_answer.kt",
            )
            return null
        }
        return parse(raw)
    }
}
