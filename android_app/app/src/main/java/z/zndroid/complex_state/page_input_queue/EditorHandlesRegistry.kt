package z.zndroid.complex_state.page_input_queue

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.atomic.AtomicLong

/**
 * Complex state: blockId -> [EditorHandle], plus the waiters that let the
 * executor ask "give me the handle for block X, or time out".
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/editor_handles_registry.rs.
 *
 * A plain lock-guarded map, no Compose state. The registry is read by coroutines
 * (the executor) that run outside every composable's scope, so a Compose
 * `mutableStateOf` here would be watched by nobody and would tie the registry's
 * lifetime to whichever composable happened to touch it first.
 *
 * Who touches it, and why:
 * - `EditableBlock` — registers a handle once its editor is ready, unregisters on
 *   dispose with [unregisterIfStillMine]. The same block id can re-mount (page
 *   reload, cascade rebuild), so the token says "this registration is mine"; a
 *   late dispose of a stale mount must not remove the newer registration for the
 *   same block id.
 * - `page_input_executor/` — reads by block id ([get]), reads by the physical
 *   editor id an item carries ([getByEditorId]), and waits with a timeout on
 *   [waitFor] when the target block's editor has not mounted yet.
 */

typealias EditorHandleToken = Long

private class Entry(val token: EditorHandleToken, val handle: EditorHandle)

private val lock = Any()
private val byBlock = HashMap<String, Entry>()
private val waitersByBlock = HashMap<String, MutableList<CompletableDeferred<Unit>>>()
private val nextToken = AtomicLong(1)

/** Registers (or replaces) the handle for [blockId]. Returns the token that identifies this registration. */
fun registerEditorHandle(blockId: String, handle: EditorHandle): EditorHandleToken {
    val token = nextToken.getAndIncrement()
    val waiters: List<CompletableDeferred<Unit>>
    synchronized(lock) {
        byBlock[blockId] = Entry(token, handle)
        waiters = waitersByBlock.remove(blockId) ?: emptyList()
    }
    for (w in waiters) w.complete(Unit)
    return token
}

/** Removes the entry only if it is still the one [token] registered. */
fun unregisterEditorHandleIfStillMine(blockId: String, token: EditorHandleToken) {
    synchronized(lock) {
        if (byBlock[blockId]?.token == token) byBlock.remove(blockId)
    }
}

/** Removes every registration. Called when a page session goes away. */
fun unregisterAllEditorHandles() {
    val waiters: List<CompletableDeferred<Unit>>
    synchronized(lock) {
        byBlock.clear()
        waiters = waitersByBlock.values.flatten()
        waitersByBlock.clear()
    }
    // Nobody is coming; let every waiter fail its wait instead of hanging.
    for (w in waiters) w.complete(Unit)
}

fun getEditorHandle(blockId: String): EditorHandle? = synchronized(lock) { byBlock[blockId]?.handle }

fun getEditorHandleByEditorId(editorId: String): EditorHandle? = synchronized(lock) {
    byBlock.values.firstOrNull { it.handle.editorId == editorId }?.handle
}

/**
 * Waits for a registration for [blockId], up to [timeoutMs]. Returns null on
 * timeout; the caller treats that as "the block is gone".
 */
suspend fun waitForEditorHandle(blockId: String, timeoutMs: Long): EditorHandle? {
    getEditorHandle(blockId)?.let { return it }

    val waiter = CompletableDeferred<Unit>()
    synchronized(lock) {
        byBlock[blockId]?.let { return it.handle }
        waitersByBlock.getOrPut(blockId) { mutableListOf() }.add(waiter)
    }

    val registered = withTimeoutOrNull(timeoutMs) { waiter.await() } != null
    return if (registered) getEditorHandle(blockId) else {
        synchronized(lock) {
            waitersByBlock[blockId]?.remove(waiter)
            if (waitersByBlock[blockId]?.isEmpty() == true) waitersByBlock.remove(blockId)
        }
        null
    }
}
