package z.zndroid.complex_state

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.util.concurrent.atomic.AtomicInteger

/**
 * The editing lock: one process-wide bool, true while a server letter is being
 * merged into an open page's live yrs doc.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/complex_state/editing_lock.rs.
 *
 * Why it exists: the merge changes the open page's live doc in place, before the
 * db write. A failed db write leaves the doc holding a merge the db does not
 * have, and the recovery drops that doc, which cannot run under a keystroke.
 * While locked, the executor holds typed text, keys and editor reports, and the
 * editors are made non-editable. Caret placement and reconcile items do NOT wait:
 * remote merges push their text while locked.
 *
 * A StateFlow rather than a Compose state: the setter runs on whatever thread
 * ApplyLetter runs on, the executor reads it off Main, and EditableBlock
 * collects it. "Tracked" and "untracked" in web's naming are the flow and the
 * plain value here.
 *
 * Android difference from web: [withEditingLock] counts holders instead of
 * flipping a bare bool. Web has one merge task, so a bool is enough there. Here
 * nothing in this file knows whether two letters can ever merge at once, and with
 * a bare bool the first one to finish would unlock the page under the second.
 * With a count the lock clears when the last holder leaves. The count is the
 * unconditional-clear rule applied per holder: every holder clears in a finally.
 */
private val editingLocked = MutableStateFlow(false)
private val holders = AtomicInteger(0)

/** For collectors (EditableBlock's editable effect). Replays the current value. */
fun plexgetEditingLockedFlow(): StateFlow<Boolean> = editingLocked

/** For the executor's wait loop. */
fun plexgetEditingLockedUntracked(): Boolean = editingLocked.value

/** Raw setter, for parity with web. Prefer [withEditingLock], which cannot forget to clear. */
fun plexsetEditingLocked(locked: Boolean) {
    editingLocked.value = locked
}

/**
 * Locks for the duration of [block] and releases in a finally, error path and
 * cancellation included. Safe to nest or overlap: the lock reads true while at
 * least one holder is inside.
 */
suspend fun <T> withEditingLock(block: suspend () -> T): T {
    if (holders.incrementAndGet() == 1) plexsetEditingLocked(true)
    try {
        return block()
    } finally {
        if (holders.decrementAndGet() == 0) plexsetEditingLocked(false)
    }
}