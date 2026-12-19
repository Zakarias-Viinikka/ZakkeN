package z.zndroid.editor

import kotlinx.coroutines.Job
import java.util.concurrent.ConcurrentHashMap

/**
 * The page ViewPage has open right now, if any. The receive path merges
 * remote letters into its live doc (web's pick_boss_for_page) so the
 * session and the db never diverge.
 */
object OpenPageRegistry {
    private val sessions = ConcurrentHashMap<String, PageSession>()
    private val closingJobs = ConcurrentHashMap<String, Job>()

    fun register(session: PageSession) {
        sessions[session.pageId] = session
    }

    /** Only removes `session` itself, never a newer session for the same page. */
    fun unregister(session: PageSession) {
        sessions.remove(session.pageId, session)
    }

    /**
     * Unregisters [session] and asynchronously flushes pending edits, destroys
     * its BossOfYrs, and destroys its PageBatcher. Tracks the job per pageId so
     * a quickly reopened ViewPage can await it before reading the DB.
     */
    fun unregisterAndClose(session: PageSession) {
        unregister(session)
        // A session whose doc ran ahead of the db must not have its queued edits
        // written on the way out; see PageSession.docIsAheadOfTheDb.
        val job = if (session.docIsAheadOfTheDb) {
            session.destroyWithoutFlushAsync()
        } else {
            session.destroyAfterFlushAsync()
        }
        closingJobs[session.pageId] = job
        job.invokeOnCompletion {
            closingJobs.remove(session.pageId, job)
        }
    }

    suspend fun awaitPendingClose(pageId: String) {
        while (true) {
            val job = closingJobs[pageId] ?: return
            job.join()
        }
    }

    /**
     * Every session open right now belongs to the world that is being wiped
     * (ResetWorld). Mark them so nothing they still hold queued is written to
     * the new world's tables, and so their close destroys them without flush.
     * The receive loop calls this synchronously before the wipe, so a ViewPage
     * disposing on Main already sees the mark.
     */
    fun markAllOpenPagesForDiscard() {
        for (session in sessions.values) session.markTheDocAsAheadOfTheDb()
    }

    fun get(pageId: String): PageSession? = sessions[pageId]

    /** Snapshot of the page ids currently open, for checks like "any ViewPage open?". */
    fun openPageIds(): Set<String> = sessions.keys.toSet()
}
