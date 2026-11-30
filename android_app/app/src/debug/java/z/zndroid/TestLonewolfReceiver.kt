package z.zndroid

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import z.zndroid.sync.owner_of_interacting_with_server.ConnState
import z.zndroid.sync.owner_of_interacting_with_server.connState
import z.zndroid.sync.owner_of_interacting_with_server.setConnState

/**
 * Debug-only. Android's stand-in for web's `enter_lonewolf` test event,
 * driven by the e2e harness over `adb shell am broadcast`.
 *
 * ENTER_LONEWOLF stops sync on purpose. The state flips synchronously, so
 * every gate read (syncMayRun) closes before the broadcast returns; nothing
 * waits for a reconnect tick. Edits keep working and pile up in
 * client_love_letter, where the sender leaves them because the gate is shut.
 *
 * Two deliberate differences from the other ways in:
 * - It does not bump the drift version the way web's
 *   `dev_actions::enter_lone_wolf` does. A bumped version outlives a
 *   restart, and the only way out of it is reconcile, which Android does
 *   not have.
 * - It does not call enterLonewolf. That function shows the "out of sync"
 *   popup, and the harness fails any step that logs one. It also maps an
 *   existing Lonewolf to Lonewolf; entering twice must not land on
 *   LonewolfAndOffline.
 *
 * READ_CONN_STATE logs the current state so the harness can read it back.
 */
class TestLonewolfReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ACTION_ENTER_LONEWOLF -> {
                val next = when (connState.value) {
                    ConnState.Connected,
                    ConnState.LoggingIn,
                    ConnState.Lonewolf -> ConnState.Lonewolf

                    ConnState.Offline,
                    ConnState.Connecting,
                    ConnState.LonewolfAndOffline,
                    ConnState.FailedToConnect -> ConnState.LonewolfAndOffline
                }
                setConnState(next)
                Log.i(TAG, "ENTER_LONEWOLF -> ${next.name}")
            }

            ACTION_READ_CONN_STATE -> Log.i(TAG, "CONN_STATE ${connState.value.name}")

            else -> return
        }
    }

    companion object {
        private const val TAG = "TestLonewolfReceiver"
        const val ACTION_ENTER_LONEWOLF = "z.zndroid.debug.ENTER_LONEWOLF"
        const val ACTION_READ_CONN_STATE = "z.zndroid.debug.READ_CONN_STATE"
    }
}
