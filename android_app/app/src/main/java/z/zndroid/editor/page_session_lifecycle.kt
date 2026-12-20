package z.zndroid.editor

import kotlinx.coroutines.Job
import rustlib.my_yrs_lib.PositionToInsert
import java.util.UUID

// The lifecycle of PageSession: readiness, flush, rebuild, and teardown.

/** True when nothing is queued and no flush is writing. */
fun PageSession.applyIsIdle(): Boolean = !batcher.hasPending()

/**
 * Asks ViewPage to rebuild this page from the db. This is the same
 * [onFailure] the batcher fires after a failed save (ViewPage's
 * `reloadToken++`), exposed for the sync path: a merge into [boss] that the
 * db write then rejected leaves [boss] ahead of `pages.blobbed_page`, and the
 * only way Android has to get a doc back in line with the db is a fresh
 * session. [onFailure] bumps Compose state, so call this on Main.
 */
fun PageSession.applyRequestRebuildFromDb() {
    onFailure()
}

suspend fun PageSession.applyFlush(): Result<Unit> = batcher.flush()

fun PageSession.applyFlushAsync() = batcher.flushAsync()

fun PageSession.applyQueueEmptyBody() {
    val last = rows.lastOrNull() ?: return
    if (last.isTitle.not()) return
    val newId = UUID.randomUUID().toString().replace("-", "")
    batcher.pushAdd(newId, "", PositionToInsert.Between(last.blockId, null))
    rows.add(BlockRow(newId, false, ""))
}

/**
 * See [docIsAheadOfTheDb]. Call before [requestRebuildFromDb]; the reset
 * wipe calls it without asking for a rebuild.
 */
fun PageSession.applyMarkTheDocAsAheadOfTheDb() {
    docIsAheadOfTheDb = true
    batcher.markTheDocAsAheadOfTheDb()
}

/**
 * Destroy [boss] and [batcher] without writing anything still queued.
 * See [docIsAheadOfTheDb]. Safe to call from Compose `onDispose`.
 */
fun PageSession.applyDestroyWithoutFlushAsync(): Job = batcher.destroyWithoutFlushAsync {
    runCatching { boss.destroy() }
}

/** Non-async [destroyWithoutFlushAsync]; awaits the batcher's teardown. */
suspend fun PageSession.applyDestroyWithoutFlush() {
    destroyWithoutFlushAsync().join()
}

/**
 * Asynchronously flush pending edits, destroy [boss], and destroy [batcher].
 * Safe to call from Compose `onDispose` without blocking the UI thread.
 */
fun PageSession.applyDestroyAfterFlushAsync(): Job = batcher.flushAndDestroyAsync {
    runCatching { boss.destroy() }
}

/**
 * Flush, destroy the yrs boss, and stop accepting further edits.
 * Call once this session has been replaced; the caller must await
 * completion before reading from the DB or calling anything else on [boss].
 */
suspend fun PageSession.applyDestroyAfterFlush() {
    destroyAfterFlushAsync().join()
}
