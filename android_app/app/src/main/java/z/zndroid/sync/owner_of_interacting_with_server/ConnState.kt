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

/**
 * ARGB colour for each state. Same table web's get_conn_color uses, except the
 * grey/yellow/purple shades this app chose. Connecting has no colour of its
 * own: while connecting, [connColorState] keeps the colour of the state before
 * it (web's `Connecting` variant carries that colour).
 */
fun connColorFor(state: ConnState): Long = when (state) {
    ConnState.Offline -> 0xFF777777
    ConnState.FailedToConnect -> 0xFF777777
    ConnState.Connecting -> 0xFF777777
    ConnState.LoggingIn -> 0xFFCCAA00
    ConnState.Connected -> 0xFF227722
    ConnState.Lonewolf -> 0xFF6A1B9A
    ConnState.LonewolfAndOffline -> 0xFF2255CC
}

private val connStateFlow = MutableStateFlow(ConnState.Offline)

val connState: StateFlow<ConnState> = connStateFlow

/**
 * Colour to paint for [connState]. Everything except Connecting follows its own
 * table; Connecting keeps the previous state's colour, so the bar does not
 * blink when the socket retries.
 */
private val connColorFlow = MutableStateFlow(connColorFor(ConnState.Offline))

val connColorState: StateFlow<Long> = connColorFlow

internal fun setConnState(next: ConnState) {
    connStateFlow.value = next
    if (next != ConnState.Connecting) connColorFlow.value = connColorFor(next)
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
