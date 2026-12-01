package z.zndroid.editor

import android.webkit.WebView

/**
 * Release stub. The debug variant holds real WebViews so the e2e command
 * bus can find an open block; release has no bus, so every method is a
 * no-op and `find` returns null.
 */
object E2eEditorRegistry {
    @Suppress("UNUSED_PARAMETER")
    fun register(blockId: String, webView: WebView) {}

    @Suppress("UNUSED_PARAMETER")
    fun unregister(blockId: String) {}

    @Suppress("UNUSED_PARAMETER")
    fun find(blockId: String): WebView? = null
}
