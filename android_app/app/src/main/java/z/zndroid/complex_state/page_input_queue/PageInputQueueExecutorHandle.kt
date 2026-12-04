package z.zndroid.complex_state.page_input_queue

import kotlinx.coroutines.channels.Channel

/**
 * `ExecutorHandle`: the executor's end of the page input queue. One per app.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/page_input_queue_executor_handle.rs.
 *
 * It is the pull side. The executor awaits [receiveNextMessage], applies whatever
 * arrives, and then acks on [tellTheQueueOwnerTheCurrentItemIsFullyApplied]. Only
 * after that ack does the owner send the next item, which is what makes "one item
 * in flight, strictly in capture order" true.
 *
 * The failure ack exists for one specific case: the item's target block never
 * became reachable. The executor says so, the owner drops the rest of the queue
 * and logs how many items went with it, and the app keeps running instead of
 * applying stale keystrokes to whatever block happens to be mounted.
 */
class ExecutorHandle(
    private val rxReceiveMessagesFromTheQueueOwnerOneItemAtATime: Channel<ExecutorMessage>,
    private val txTellTheQueueOwnerTheCurrentItemIsFullyApplied: Channel<ItemOutcome>,
) {
    /** Next message from the owner. null means the owner task is gone. */
    suspend fun receiveNextMessage(): ExecutorMessage? =
        try {
            rxReceiveMessagesFromTheQueueOwnerOneItemAtATime.receive()
        } catch (e: kotlinx.coroutines.channels.ClosedReceiveChannelException) {
            null
        }

    /** Non-blocking poll, for "anything that arrived while I was busy". */
    fun tryReceiveNextMessage(): ExecutorMessage? {
        val result = rxReceiveMessagesFromTheQueueOwnerOneItemAtATime.tryReceive()
        return when {
            result.isSuccess -> result.getOrThrow()
            result.isClosed -> {
                android.util.Log.e(
                    "PageInputQueue",
                    "err_msg=page input queue owner is gone, " +
                        "method=tryReceiveNextMessage, " +
                        "file=complex_state/page_input_queue/PageInputQueueExecutorHandle.kt",
                )
                null
            }
            else -> null
        }
    }

    fun tellTheQueueOwnerTheCurrentItemIsFullyApplied(outcome: ItemOutcome) {
        val result = txTellTheQueueOwnerTheCurrentItemIsFullyApplied.trySend(outcome)
        if (result.isFailure) {
            android.util.Log.e(
                "PageInputQueue",
                "err_msg=page input queue owner is gone, method=ack, " +
                    "file=complex_state/page_input_queue/PageInputQueueExecutorHandle.kt",
                result.exceptionOrNull(),
            )
        }
    }
}
