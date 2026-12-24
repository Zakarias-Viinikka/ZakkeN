package z.zndroid

import android.app.Application
import android.util.Log
import com.z_db.android_mascot.uniffiEnsureInitialized as ensureDbInitialized
import rustlib.client_table_blueprints.uniffiEnsureInitialized as ensureBlueprintsInitialized
import uniffi.protocol.uniffiEnsureInitialized as ensureProtocolInitialized
import rustlib.server_link.uniffiEnsureInitialized as ensureServerLinkInitialized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import z.zndroid.complex_state.page_input_queue.plexgetPageInputQueueCallerHandle
import z.zndroid.Storage.SessionManager
import z.zndroid.complex_state.page_input_queue.plexsetPageInputQueueCallerHandle
import z.zndroid.complex_state.page_input_queue.spawnTaskAndGetHandles
import z.zndroid.page_input_executor.runExecutor
import z.zndroid.sync.owner_of_interacting_with_server.connectToSocket
import z.zndroid.sync.owner_of_interacting_with_server.loadNeedsReconcile

class MainApplication : Application() {
    override fun onCreate() {
        super.onCreate()

        // Ensure native bindings are verified and loaded
        ensureProtocolInitialized()
        ensureDbInitialized()
        ensureBlueprintsInitialized()
        ensureServerLinkInitialized()

        // The page input queue and its executor. One queue, one executor, for the
        // whole app: an item cannot land on a block the queue did not choose, and
        // one executor means "one item in flight" is a fact rather than a hope.
        // Both exist before any page is composed, because a block registers an
        // editor handle the moment its editor is ready.
        val (queueCallerHandle, queueExecutorHandle) = spawnTaskAndGetHandles()
        plexsetPageInputQueueCallerHandle(queueCallerHandle)
        val appScope = CoroutineScope(Dispatchers.Default + SupervisorJob())
        appScope.launch { runExecutor(queueExecutorHandle) }

        // Initialize the database once for the entire app lifecycle on a
        // background thread. If init fails, readyDeferred completes
        // exceptionally, so awaitReady() below throws instead of hanging.
        // The exception is logged rather than allowed to kill the process:
        // every DB call will return NotReady and the UI can show a popup.
        val dbInitScope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        dbInitScope.launch {
            try {
                DbManager.init(this@MainApplication)
                DbManager.awaitReady()
                SessionManager.initialize()
                // Load the NeedsReconcile gate BEFORE connectToSocket: the socket
                // comes up ready to run, and syncMayRun() must already be false
                // when the first letter or login reply arrives. See NeedsReconcile.kt.
                loadNeedsReconcile()
                connectToSocket()
                z.zndroid.embed.Embedder.init(this@MainApplication)
                // Re-embeds open pages every minute, like web's vec_embed/task.rs.
                z.zndroid.embed.spawnTaskToRecalcVecEmbeddingsEveryMinute(dbInitScope)
            } catch (e: Throwable) {
                Log.e("MainApplication", "DB init failed; app is running without a database", e)
            }
        }

        // No browser input capture on Android: keys come from the in-app
        // keyboard (sendKeyboardInput) and taps from editor_host.html's click
        // classifier; both go straight into the page input queue.

        if (plexgetPageInputQueueCallerHandle() == null) {
            Log.e(
                "MainApplication",
                "err_msg=page input queue caller handle was not stored, " +
                    "method=onCreate, file=MainApplication.kt",
            )
        }
    }
}