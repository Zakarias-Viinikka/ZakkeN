package z.zndroid.complex_state.page_input_queue

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * Main entry for the page input queue: one owner task, two handles.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/page_input_queue_main.rs.
 *
 * Every piece of user input on the page goes through here, in capture order, one
 * item in flight at a time, and the executor in `page_input_executor/` applies
 * each item only once its target block's editor is ready. This file is the
 * caller pov: [spawnTaskAndGetHandles] and the global handle getter.
 *
 * Who touches this:
 * - `MainApplication.onCreate` — calls [spawnTaskAndGetHandles] once, stores the
 *   caller handle with [plexsetPageInputQueueCallerHandle], and hands the
 *   executor handle to the executor task.
 * - `complex_state/page_input_queue/Focus.kt` (`atStart`, `atEnd`, `atPos`,
 *   `stay`) — reads the caller handle and pushes a caret destination.
 * - `EditableBlock` — reads the caller handle and pushes captured input and
 *   reconcile requests.
 * - `PageSession` — reads the caller handle and pushes caret destinations at the
 *   end of its structural methods.
 */
private var callerHandle: CallerHandle? = null
private var queueScope: CoroutineScope? = null

/**
 * Spawns the queue owner and returns the two handles. Main never touches a
 * channel: both are made here.
 */
fun spawnTaskAndGetHandles(): Pair<CallerHandle, ExecutorHandle> {
    val txGiveInputToTheQueueOwnerSoTheExecutorAppliesItInOrder =
        Channel<InputToTheQueueOwner>(Channel.UNLIMITED)
    val txSendItemsToTheExecutor = Channel<ExecutorMessage>(Channel.UNLIMITED)
    val txTellTheQueueOwnerTheCurrentItemIsFullyApplied = Channel<ItemOutcome>(Channel.UNLIMITED)

    val scope = CoroutineScope(Dispatchers.Default + SupervisorJob())
    scope.launch {
        runOwnerTask(
            txGiveInputToTheQueueOwnerSoTheExecutorAppliesItInOrder,
            txSendItemsToTheExecutor,
            txTellTheQueueOwnerTheCurrentItemIsFullyApplied,
        )
    }
    queueScope = scope

    return CallerHandle(txGiveInputToTheQueueOwnerSoTheExecutorAppliesItInOrder) to
        ExecutorHandle(
            txSendItemsToTheExecutor,
            txTellTheQueueOwnerTheCurrentItemIsFullyApplied,
        )
}

/** Stores the caller handle for the whole app. Called once from MainApplication. */
fun plexsetPageInputQueueCallerHandle(handle: CallerHandle) {
    if (callerHandle != null) {
        android.util.Log.e(
            "PageInputQueue",
            "err_msg=page input queue caller handle was set twice, " +
                "method=plexsetPageInputQueueCallerHandle, " +
                "file=complex_state/page_input_queue/PageInputQueueMain.kt",
        )
    }
    callerHandle = handle
}

fun plexgetPageInputQueueCallerHandle(): CallerHandle? = callerHandle

/** Cancels the owner task. Only the process going away should call this. */
fun shutDownPageInputQueue() {
    queueScope?.cancel()
    queueScope = null
    callerHandle = null
}
