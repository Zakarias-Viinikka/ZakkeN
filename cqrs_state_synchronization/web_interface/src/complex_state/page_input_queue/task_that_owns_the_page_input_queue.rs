//! The task that owns the page input queue: one `VecDeque<QueuedInput>` and one
//! busy flag, and the rules that turn a channel of user input into a strictly
//! ordered stream the executor consumes one item at a time.
//!
//! It must not depend on the db, the DOM or Leptos signals. Every message that
//! arrives on the inbox is already in the channel before this task runs, so when
//! a captured keystroke races a caret placement from a structural callback, the
//! order the owner sees is the order the browser captured them in.
//!
//! Rules:
//! - Idle and queue non-empty: send the head to the executor, set busy.
//! - A `PlaceCaret` or `StayWhereYouAre` arriving while busy is forwarded
//!   straight to the executor as the in-flight item's destination. It is NOT
//!   queued: queueing it behind the typed characters that follow is exactly the
//!   bug this whole thing exists to remove.
//! - While idle, `PlaceCaret` is a normal item and `StayWhereYouAre` is dropped
//!   with a log.
//! - On an item-done ack with an empty queue: send `QueueWentIdle`.
//! - On a failure ack: clear the queue, log the count, and go idle.

use std::collections::VecDeque;

use futures_channel::mpsc::UnboundedReceiver;
use futures_channel::mpsc::UnboundedSender;
use futures_util::StreamExt;

use super::queued_input::{
    CaretDestination, ExecutorMessage, InputToTheQueueOwner, ItemOutcome, QueuedInput,
};

pub(crate) async fn run_owner_task(
    mut rx_receive_input_from_callers: UnboundedReceiver<InputToTheQueueOwner>,
    tx_send_items_to_the_executor: UnboundedSender<ExecutorMessage>,
    mut rx_receive_the_executors_ack: UnboundedReceiver<ItemOutcome>,
) {
    let mut queue: VecDeque<QueuedInput> = VecDeque::new();
    let mut busy = false;

    loop {
        // Drain first. A captured item is already in the channel before this
        // task runs, so draining before any decision keeps capture order.
        loop {
            match rx_receive_input_from_callers.try_recv() {
                Ok(incoming) => {
                    accept(incoming, busy, &mut queue, &tx_send_items_to_the_executor);
                }
                Err(futures_channel::mpsc::TryRecvError::Empty) => break,
                Err(futures_channel::mpsc::TryRecvError::Closed) => {
                    leptos::logging::error!(
                        "err_msg=page input queue inbox closed, \
                         method=run_owner_task, \
                         file=complex_state/page_input_queue/task_that_owns_the_page_input_queue.rs"
                    );
                    return;
                }
            }
        }

        if !busy && !queue.is_empty() {
            if let Some(head) = queue.pop_front() {
                busy = true;
                send_to_executor(
                    &tx_send_items_to_the_executor,
                    ExecutorMessage::ApplyThisItem(head),
                );
            }
        }

        if busy {
            let ack_next = rx_receive_the_executors_ack.next();
            let inbox_next = rx_receive_input_from_callers.next();
            futures_util::pin_mut!(ack_next, inbox_next);
            match futures_util::future::select(ack_next, inbox_next).await {
                futures_util::future::Either::Left((Some(outcome), _)) => {
                    busy = false;
                    match outcome {
                        ItemOutcome::Finished => {
                            if queue.is_empty() {
                                send_to_executor(
                                    &tx_send_items_to_the_executor,
                                    ExecutorMessage::QueueWentIdle,
                                );
                            }
                        }
                        ItemOutcome::FailedAndQueuedInputShouldBeDropped => {
                            let dropped = queue.len();
                            queue.clear();
                            leptos::logging::error!(
                                "page input queue: target editor never became reachable; \
                                 dropped {dropped} queued item(s)"
                            );
                            send_to_executor(
                                &tx_send_items_to_the_executor,
                                ExecutorMessage::QueueWentIdle,
                            );
                        }
                    }
                }
                futures_util::future::Either::Left((None, _)) => {
                    leptos::logging::error!(
                        "err_msg=executor is gone, method=run_owner_task, \
                         file=complex_state/page_input_queue/task_that_owns_the_page_input_queue.rs"
                    );
                    return;
                }
                futures_util::future::Either::Right((Some(incoming), _)) => {
                    accept(incoming, busy, &mut queue, &tx_send_items_to_the_executor);
                }
                futures_util::future::Either::Right((None, _)) => {
                    leptos::logging::error!(
                        "err_msg=page input queue inbox closed, \
                         method=run_owner_task, \
                         file=complex_state/page_input_queue/task_that_owns_the_page_input_queue.rs"
                    );
                    return;
                }
            }
        } else if let Some(incoming) = rx_receive_input_from_callers.next().await {
            accept(incoming, busy, &mut queue, &tx_send_items_to_the_executor);
        } else {
            leptos::logging::error!(
                "err_msg=page input queue inbox closed, method=run_owner_task, \
                 file=complex_state/page_input_queue/task_that_owns_the_page_input_queue.rs"
            );
            return;
        }
    }
}

fn accept(
    incoming: InputToTheQueueOwner,
    busy: bool,
    queue: &mut VecDeque<QueuedInput>,
    tx_send_items_to_the_executor: &UnboundedSender<ExecutorMessage>,
) {
    match incoming {
        InputToTheQueueOwner::StayWhereYouAre => {
            if busy {
                send_to_executor(
                    tx_send_items_to_the_executor,
                    ExecutorMessage::CaretDestinationForTheItemThatIsInFlight(
                        CaretDestination::StayWhereYouAre,
                    ),
                );
            } else {
                leptos::logging::log!(
                    "page input queue: dropped a stay-where-you-are while idle \
                     (nothing was in flight to answer)"
                );
            }
        }
        InputToTheQueueOwner::Input(item) => {
            if busy {
                if let QueuedInput::PlaceCaret {
                    block_id, place, ..
                } = &item
                {
                    send_to_executor(
                        tx_send_items_to_the_executor,
                        ExecutorMessage::CaretDestinationForTheItemThatIsInFlight(
                            CaretDestination::PlaceCaretAt {
                                block_id: block_id.clone(),
                                place: *place,
                            },
                        ),
                    );
                    return;
                }
            }
            queue.push_back(item);
        }
    }
}

fn send_to_executor(tx: &UnboundedSender<ExecutorMessage>, message: ExecutorMessage) {
    if let Err(e) = tx.unbounded_send(message) {
        leptos::logging::error!(
            "err_msg=executor is gone: {e}, method=send_to_executor, \
             file=complex_state/page_input_queue/task_that_owns_the_page_input_queue.rs"
        );
    }
}
