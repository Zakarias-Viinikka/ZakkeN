package z.zndroid.sync.owner_of_interacting_with_server

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Mirrors web's ConnState. */
enum class ConnState {
    Offline,
    Connecting,
    LoggingIn,
    Connected,
    Lonewolf,
    LonewolfAndOffline,
    FailedToConnect,
}

private val connStateFlow = MutableStateFlow(ConnState.Offline)

val connState: StateFlow<ConnState> = connStateFlow

internal fun setConnState(next: ConnState) {
    connStateFlow.value = next
}

/**
 * True only when sync is allowed to run.
 *
 * Was "state == Connected". Now also requires the import/reconcile flag to
 * be clear: an import rebuilt every page in a new yrs lineage, and a letter
 * from the old lineage must not merge into the fresh one (see
 * docs/sync_and_drift.md "Lineage"). Same predicate web's sync_may_run uses.
 */
fun syncMayRun(): Boolean =
    connStateFlow.value == ConnState.Connected && !needsReconcile.value
