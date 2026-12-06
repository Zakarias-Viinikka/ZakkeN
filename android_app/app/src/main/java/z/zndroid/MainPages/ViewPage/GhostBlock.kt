package z.zndroid.MainPages.ViewPage

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import z.zndroid.editor.BlockRow
import z.zndroid.editor.GhostRow
import z.zndroid.editor.PageSession
import z.zndroid.markdown_conversion.Cm

/**
 * One entry of the ViewPage list: either a live block or a ghost (a block that was just
 * deleted and is playing its drop animation). rowIndex is the index into
 * PageSession.rows (what session operations need).
 */
sealed interface PageListEntry {
    val key: String

    class Real(val row: BlockRow, val rowIndex: Int) : PageListEntry {
        override val key: String get() = row.blockId
    }

    class Ghost(val ghost: GhostRow) : PageListEntry {
        override val key: String get() = ghost.blockId
    }
}

/**
 * Merges rows and ghosts. A ghost is placed right after the row it was below when it
 * was deleted (anchor). A ghost whose anchor is gone goes at the end. A ghost whose id
 * collides with a live row (remote re-add) or another ghost is skipped, because the
 * page's keys must be unique.
 */
fun buildPageEntries(session: PageSession): List<PageListEntry> {
    val rows = session.rows
    val liveIds = HashSet<String>(rows.size * 2)
    rows.forEach { liveIds.add(it.blockId) }
    val ghostsByAnchor = HashMap<String, MutableList<GhostRow>>()
    val orphans = ArrayList<GhostRow>()
    val seen = HashSet<String>()
    for (g in session.ghosts) {
        if (g.blockId in liveIds || !seen.add(g.blockId)) continue
        if (g.anchorBlockId in liveIds) {
            ghostsByAnchor.getOrPut(g.anchorBlockId) { ArrayList() }.add(g)
        } else {
            orphans.add(g)
        }
    }
    val out = ArrayList<PageListEntry>(rows.size + session.ghosts.size)
    rows.forEachIndexed { i, row ->
        out.add(PageListEntry.Real(row, i))
        ghostsByAnchor[row.blockId]?.forEach { out.add(PageListEntry.Ghost(it)) }
    }
    orphans.forEach { out.add(PageListEntry.Ghost(it)) }
    return out
}

/**
 * Display-only copy of a deleted block playing the lab's Drop variant
 * (DeletingBlockLab): lift 200 ms, then 300 ms fall with 3 deg tilt and a fade,
 * 120 ms pause, 120 ms height collapse, then the ghost is removed.
 *
 * This composable draws nothing. The ghost is a div in the host page, because
 * that is where the page's blocks are: a Compose animation would have to be
 * positioned against a document it does not own. The host page reports back when
 * the animation ends, and that is when the ghost leaves the session.
 */
@Composable
fun GhostBlock(ghost: GhostRow, onDone: () -> Unit) {
    val currentOnDone by rememberUpdatedState(onDone)
    DisposableEffect(ghost.blockId) {
        Cm.addGhost(ghost.blockId, ghost.text) { currentOnDone() }
        onDispose { Cm.removeGhost(ghost.blockId) }
    }
}