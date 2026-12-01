package z.zndroid.editor

import android.webkit.WebView

/**
 * Release stub. The debug variant holds real WebViews so the e2e command
 * bus can find an open block; release has no bus, so every method is a
 * no-op and `find` returns null. The counters read as "nothing in flight,
 * nothing stale", which is what the app is doing in release anyway.
 */
object E2eEditorRegistry {
    @Suppress("UNUSED_PARAMETER")
    fun register(blockId: String, webView: WebView) {}

    @Suppress("UNUSED_PARAMETER")
    fun unregister(blockId: String) {}

    @Suppress("UNUSED_PARAMETER")
    fun find(blockId: String): WebView? = null

    fun eventReceived() {}

    fun eventHandled() {}

    fun inflightEvents(): Int = 0

    fun noteStaleDrop() {}

    fun staleDrops(): Int = 0

    fun resetCounters() {}
}