package z.zndroid.editor

import android.webkit.WebView
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Debug-only. Lets the e2e command bus reach the WebView behind a block,
 * so a test can focus it and type. Release builds get a no-op stub; see
 * src/release/java/z/zndroid/editor/E2eEditorRegistry.kt.
 *
 * Registration happens in EditableBlock's DisposableEffect, so this map
 * holds exactly the blocks with a live WebView right now.
 *
 * It also carries the editor's event counters. An event is "received" on the
 * WebView's JS thread (CmHost.postEvent) and "handled" once the Main-thread
 * handler for it has finished (handleChanges / handleKeyIntent). A step
 * runner waits for zero in flight before calling the editor settled.
 *
 * [noteStaleDrop] is a correctness alarm, not a statistic: a change that is
 * dropped because the row moved on means CM6 and the Kotlin shadow have
 * diverged, which loses or scrambles typed text. In a test with no remote
 * editing there is no legitimate reason for it to fire.
 */
object E2eEditorRegistry {
    private val editors = ConcurrentHashMap<String, WebView>()
    private val inflight = AtomicInteger(0)
    private val stale = AtomicInteger(0)

    fun register(blockId: String, webView: WebView) {
        editors[blockId] = webView
    }

    fun unregister(blockId: String) {
        editors.remove(blockId)
    }

    fun find(blockId: String): WebView? = editors[blockId]

    // ---- instrumentation -------------------------------------------------

    fun eventReceived() {
        inflight.incrementAndGet()
    }

    fun eventHandled() {
        if (inflight.decrementAndGet() < 0) inflight.set(0)
    }

    fun inflightEvents(): Int = inflight.get()

    fun noteStaleDrop() {
        stale.incrementAndGet()
    }

    fun staleDrops(): Int = stale.get()

    /** Called at the start of a run so the numbers describe that run only. */
    fun resetCounters() {
        inflight.set(0)
        stale.set(0)
    }
}