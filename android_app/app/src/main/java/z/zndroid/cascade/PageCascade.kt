package z.zndroid.cascade

import cascade.Config
import cascade.Mode

/**
 * One cascade engine per open page. Maps the page's String list keys (block ids, ghost
 * ids) to the Long ids the engine wants, and keeps the engine's block set + order in
 * line with the list the UI shows.
 *
 * sync() is called from a SideEffect in ViewPage (after composition, before layout), so
 * blocks exist in the engine before the host page reports their sizes.
 * Newly added blocks are "snapped" (placed at their slot immediately); every other
 * block animates to its new position (the cascade).
 *
 * Android addition: the page's blocks are divs inside one WebView, not Compose
 * children, so positions have to leave the engine some other way than a
 * graphicsLayer reading yState. [attachPositionSink] takes them, and
 * [reportHeight] is the way back in from the host page's ResizeObserver.
 */
class PageCascade : AutoCloseable {
    val controller = CascadeController(pageCascadeConfig())
    private val ids = HashMap<String, Long>()
    private val keys = HashMap<Long, String>()
    private var nextId = 1L
    private val inEngine = HashSet<Long>()
    private var lastOrder: List<Long> = emptyList()
    private var positionSink: ((List<Pair<String, Float>>) -> Unit)? = null

    fun idOf(key: String): Long = ids.getOrPut(key) {
        val id = nextId++
        keys[id] = key
        id
    }

    fun sync(keys: List<String>) {
        val order = keys.map { idOf(it) }
        if (order == lastOrder) return
        val isFirstSync = lastOrder.isEmpty()
        val current = order.toHashSet()
        for (id in inEngine.filter { it !in current }) {
            controller.removeBlock(id)
            inEngine.remove(id)
        }
        val added = order.filter { inEngine.add(it) }
        for (id in added) controller.addBlock(id, 0, ESTIMATED_BLOCK_HEIGHT_DP)
        val snapIds = if (isFirstSync) order else added
        controller.commitOrder(listOf(order), snapIds)
        lastOrder = order
        // The engine only reports a block whose y CHANGED. The top block's y is
        // 0 and it never moves, so it would never be reported — and the host
        // page needs a y for every block before it will build that block's
        // editor (a block with no y sits at the origin and looks like it is on
        // screen). So the first sync pushes all of them.
        if (isFirstSync) emitAllPositions()
    }

    /** The engine's y for every block it knows, in dp. */
    private fun emitAllPositions() {
        val sink = positionSink ?: return
        val out = ArrayList<Pair<String, Float>>(ids.size)
        for ((key, id) in ids) out.add(key to controller.yState(id).floatValue)
        if (out.isNotEmpty()) sink(out)
    }

    /**
     * The height the host page measured for [key], in dp. Ignored by the engine
     * for a block it does not know (one that has already been removed can report
     * one last size).
     */
    fun reportHeight(key: String, heightDp: Float) {
        if (heightDp <= 0f) return
        controller.setHeight(idOf(key), heightDp)
    }

    /**
     * Where the engine's positions go: [sink] gets (block id, y in dp) for every
     * block whose y changed. Called on Main, already mapped back to the page's
     * String keys so the caller only has to hand them to the host page.
     */
    fun attachPositionSink(sink: (List<Pair<String, Float>>) -> Unit) {
        positionSink = sink
        // The first sync happens in a SideEffect, which can run before this
        // DisposableEffect attaches the sink. Its all-positions push would then
        // have gone nowhere, and the top block — whose y is 0 and never changes,
        // so the engine never reports it again — would have no y at all in the
        // host page, and so no editor. Push them now, whenever the first sync
        // has already happened.
        if (lastOrder.isNotEmpty()) emitAllPositions()
        controller.onMoved = { moved ->
            val out = ArrayList<Pair<String, Float>>(moved.size)
            for ((id, y) in moved) {
                val key = keys[id] ?: continue
                out.add(key to y)
            }
            if (out.isNotEmpty()) sink(out)
        }
    }

    override fun close() {
        controller.onMoved = null
        positionSink = null
        controller.close()
    }

    companion object {
        // Until a block reports its real size. Roughly one line of body text + padding.
        private const val ESTIMATED_BLOCK_HEIGHT_DP = 32f
    }
}

// Single column, no outer padding (ViewPage supplies its own 16dp), 8dp between blocks
// (what the old LazyColumn spacedBy(8.dp) gave). FALL = blocks cascade downward.
private fun pageCascadeConfig(): Config = Config(
    blockGap = 8f,
    topPad = 0f,
    edgePad = 0f,
    pageGap = 0f,
    minPageH = 0f,
    blockW = 300f,
    mode = Mode.FALL,
)