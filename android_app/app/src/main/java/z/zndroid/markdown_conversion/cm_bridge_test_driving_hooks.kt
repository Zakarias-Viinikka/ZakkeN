package z.zndroid.markdown_conversion

import android.webkit.ValueCallback
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

// ---- test-driving hooks --------------------------------------------
// Used by the Android debug action runner (e2e_android_tests). They make
// CM6 produce ordinary user transactions, so every downstream path
// (updateListener -> "changes" -> Kotlin) sees exactly what a real
// keypress would produce. Release builds still carry them; the entry
// points that call them live in src/debug.
//
// The callbacks fire once the op has actually run, so a runner can await
// it instead of sleeping.
//
// The implementations live here; `Cm` keeps the same public functions and
// forwards one line each.

internal object CmBridgeTestDrivingHooks {

    /** Insert [text] at the caret, one CM transaction per code point. */
    fun userType(id: String, text: String, onDone: (Int) -> Unit = {}) {
        Cm.withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.userType(${Cm.jsonQuote(id)}, ${Cm.jsonQuote(text)})") { raw ->
                runCatching { onDone(raw?.trim()?.toIntOrNull() ?: 0) }
            }
        }
    }

    /** Run [key] through CM6's own keymap chain. [onDone] gets whether it was handled. */
    fun userKey(id: String, key: String, onDone: (Boolean) -> Unit = {}) {
        Cm.withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.userKey(${Cm.jsonQuote(id)}, ${Cm.jsonQuote(key)})") { raw ->
                runCatching { onDone(raw?.trim() == "true") }
            }
        }
    }

    /** Replace the whole document through an ordinary user transaction. */
    fun userClear(id: String, onDone: (Boolean) -> Unit = {}) {
        Cm.withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.userClear(${Cm.jsonQuote(id)})") { raw ->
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
        Cm.withReady(id) { webView ->
            webView.evaluateJavascript(
                "JSON.stringify(cmBridge.markerDecorationCounts(${Cm.jsonQuote(id)}))",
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
        Cm.withReady(id) { webView ->
            webView.evaluateJavascript(
                "JSON.stringify(cmBridge.wikilinkLabels(${Cm.jsonQuote(id)}))",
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
        Cm.withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.hasFocus(${Cm.jsonQuote(id)})") { raw ->
                runCatching { onDone(raw?.trim() == "true") }
            }
        }
    }

    fun getText(id: String, cb: (String) -> Unit) {
        Cm.withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.getText(${Cm.jsonQuote(id)})", ValueCallback { raw ->
                val parsed = runCatching { JSONTokener(raw).nextValue() }.getOrNull()
                cb(parsed as? String ?: "")
            })
        }
    }

    fun getSelection(id: String, cb: (Int, Int) -> Unit) {
        Cm.withReady(id) { webView ->
            webView.evaluateJavascript("cmBridge.getSelection(${Cm.jsonQuote(id)})", ValueCallback { raw ->
                val arr = runCatching { JSONTokener(raw).nextValue() as? JSONArray }.getOrNull()
                if (arr == null) cb(0, 0)
                else cb(arr.optInt(0, 0), arr.optInt(1, 0))
            })
        }
    }
}
