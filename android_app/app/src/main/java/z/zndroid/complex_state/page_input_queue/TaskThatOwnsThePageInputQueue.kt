package z.zndroid.complex_state.page_input_queue

import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ClosedReceiveChannelException
import kotlinx.coroutines.selects.select

/**
 * The task that owns the page input queue: one `ArrayDeque<QueuedInput>` and one
 * busy flag, and the rules that turn a channel of user input into a strictly
 * ordered stream the executor consumes one item at a time.
 *
 * Mirror of
 * cqrs_state_synchronization/web_interface/src/complex_state/page_input_queue/task_that_owns_the_page_input_queue.rs.
 *
 * It must not depend on the db, the UI or Compose state. Every message that
 * arrives on the inbox is already in the channel before this task runs, so when
 * a captured keystroke races a caret placement from a structural callback, the
 * order the owner sees is the order in which they were captured.
 *
 * Rules:
 * - Idle and queue non-empty: send the head to the executor, set busy.
 * - A [QueuedInput.PlaceCaret] or [InputToTheQueueOwner.StayWhereYouAre]
 *   arriving while busy is forwarded straight to the executor as the in-flight
 *   item's destination. It is NOT queued: queueing it behind the typed
 *   characters that follow is exactly the bug this whole thing exists to remove.
 * - While idle, [QueuedInput.PlaceCaret] is a normal item and
 *   [InputToTheQueueOwner.StayWhereYouAre] is dropped with a log.
 * - On an item-done ack with an empty queue: send [ExecutorMessage.QueueWentIdle].
 * - On a failure ack: clear the queue, log the count, and go idle.
 */
internal suspend fun runOwnerTask(
    rxReceiveInputFromCallers: Channel<InputToTheQueueOwner>,
    txSendItemsToTheExecutor: Channel<ExecutorMessage>,
    rxReceiveTheExecutorsAck: Channel<ItemOutcome>,
) {
    val queue = ArrayDeque<QueuedInput>()
    var busy = false

    while (true) {
        // Drain first. A captured item is already in the channel before this
        // task runs, so draining before any decision keeps capture order.
        while (true) {
            val next = rxReceiveInputFromCallers.tryReceive()
            if (next.isSuccess) {
                accept(next.getOrThrow(), busy, queue, txSendItemsToTheExecutor)
            } else if (next.isClosed) {
                android.util.Log.e(
                    "PageInputQueue",
                    "err_msg=page input queue inbox closed, method=runOwnerTask, " +
                        "file=complex_state/page_input_queue/TaskThatOwnsThePageInputQueue.kt",
                )
                return
            } else {
                break
            }
        }

        if (!busy && queue.isNotEmpty()) {
            val head = queue.removeFirst()
            busy = true
            sendToExecutor(txSendItemsToTheExecutor, ExecutorMessage.ApplyThisItem(head))
        }

        if (busy) {
            try {
                select<Unit> {
                    rxReceiveTheExecutorsAck.onReceive { outcome ->
                        busy = false
                        when (outcome) {
                            is ItemOutcome.Finished -> {
                                if (queue.isEmpty()) {
                                    sendToExecutor(
                                        txSendItemsToTheExecutor,
                                        ExecutorMessage.QueueWentIdle,
                                    )
                                }
                            }
                            is ItemOutcome.FailedAndQueuedInputShouldBeDropped -> {
                                val dropped = queue.size
                                queue.clear()
                                android.util.Log.e(
                                    "PageInputQueue",
                                    "page input queue: target editor never became reachable; " +
                                        "dropped $dropped queued item(s)",
                                )
                                sendToExecutor(
                                    txSendItemsToTheExecutor,
                                    ExecutorMessage.QueueWentIdle,
                                )
                            }
                        }
                    }
                    rxReceiveInputFromCallers.onReceive { incoming ->
                        accept(incoming, busy, queue, txSendItemsToTheExecutor)
                    }
                }
            } catch (e: ClosedReceiveChannelException) {
                android.util.Log.e(
                    "PageInputQueue",
                    "err_msg=a channel closed while the owner was busy, method=runOwnerTask, " +
                        "file=complex_state/page_input_queue/TaskThatOwnsThePageInputQueue.kt",
                    e,
                )
                return
            }
        } else {
            val incoming = try {
                rxReceiveInputFromCallers.receive()
            } catch (e: ClosedReceiveChannelException) {
                android.util.Log.e(
                    "PageInputQueue",
                    "err_msg=page input queue inbox closed, method=runOwnerTask, " +
                        "file=complex_state/page_input_queue/TaskThatOwnsThePageInputQueue.kt",
                    e,
                )
                return
            }
            accept(incoming, busy, queue, txSendItemsToTheExecutor)
        }
    }
}

private fun accept(
    incoming: InputToTheQueueOwner,
    busy: Boolean,
    queue: ArrayDeque<QueuedInput>,
    txSendItemsToTheExecutor: Channel<ExecutorMessage>,
) {
    when (incoming) {
        is InputToTheQueueOwner.StayWhereYouAre -> {
            if (busy) {
                sendToExecutor(
                    txSendItemsToTheExecutor,
                    ExecutorMessage.CaretDestinationForTheItemThatIsInFlight(
                        CaretDestination.StayWhereYouAre
                    ),
                )
            } else {
                android.util.Log.i(
                    "PageInputQueue",
                    "page input queue: dropped a stay-where-you-are while idle " +
                        "(nothing was in flight to answer)",
                )
            }
        }
        is InputToTheQueueOwner.Input -> {
            val item = incoming.item
            if (busy && item is QueuedInput.PlaceCaret) {
                sendToExecutor(
                    txSendItemsToTheExecutor,
                    ExecutorMessage.CaretDestinationForTheItemThatIsInFlight(
                        CaretDestination.PlaceCaretAt(item.blockId, item.place)
                    ),
                )
                return
            }
            queue.addLast(item)
        }
    }
}

private fun sendToExecutor(tx: Channel<ExecutorMessage>, message: ExecutorMessage) {
    val result = tx.trySend(message)
    if (result.isFailure) {
        android.util.Log.e(
            "PageInputQueue",
            "err_msg=executor is gone, method=sendToExecutor, " +
                "file=complex_state/page_input_queue/TaskThatOwnsThePageInputQueue.kt",
            result.exceptionOrNull(),
        )
    }
}
