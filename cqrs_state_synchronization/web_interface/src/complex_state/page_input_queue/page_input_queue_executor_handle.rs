//! `ExecutorHandle`: the executor's end of the page input queue. One per app.
//!
//! It is the pull side. The executor awaits
//! `rx_receive_messages_from_the_queue_owner_one_item_at_a_time`, applies
//! whatever arrives, and then acks on
//! `tx_tell_the_queue_owner_the_current_item_is_fully_applied`. Only after that
//! ack does the owner send the next item, which is what makes "one item in
//! flight, strictly in capture order" true.
//!
//! The failure ack exists for one specific case: the item's target block never
//! became reachable. The executor says so, the owner drops the rest of the queue
//! and logs how many items went with it, and the app keeps running instead of
//! applying stale keystrokes to whatever block happens to be mounted.

use futures_channel::mpsc::UnboundedReceiver;
use futures_channel::mpsc::UnboundedSender;
use futures_util::StreamExt;

use super::queued_input::{ExecutorMessage, ItemOutcome};

pub struct ExecutorHandle {
    pub(crate) rx_receive_messages_from_the_queue_owner_one_item_at_a_time:
        UnboundedReceiver<ExecutorMessage>,
    pub(crate) tx_tell_the_queue_owner_the_current_item_is_fully_applied:
        UnboundedSender<ItemOutcome>,
}

impl ExecutorHandle {
    pub(crate) fn new(
        rx_receive_messages_from_the_queue_owner_one_item_at_a_time: UnboundedReceiver<
            ExecutorMessage,
        >,
        tx_tell_the_queue_owner_the_current_item_is_fully_applied: UnboundedSender<ItemOutcome>,
    ) -> Self {
        Self {
            rx_receive_messages_from_the_queue_owner_one_item_at_a_time,
            tx_tell_the_queue_owner_the_current_item_is_fully_applied,
        }
    }

    /// Next message from the owner. None means the owner task is gone.
    pub async fn receive_next_message(&mut self) -> Option<ExecutorMessage> {
        self.rx_receive_messages_from_the_queue_owner_one_item_at_a_time
            .next()
            .await
    }

    /// Non-blocking poll, for "anything that arrived while I was busy".
    pub fn try_receive_next_message(&mut self) -> Option<ExecutorMessage> {
        match self
            .rx_receive_messages_from_the_queue_owner_one_item_at_a_time
            .try_recv()
        {
            Ok(next) => Some(next),
            Err(futures_channel::mpsc::TryRecvError::Empty) => None,
            Err(futures_channel::mpsc::TryRecvError::Closed) => {
                leptos::logging::error!(
                    "err_msg=page input queue owner is gone, \
                     method=try_receive_next_message, \
                     file=complex_state/page_input_queue/page_input_queue_executor_handle.rs"
                );
                None
            }
        }
    }

    pub fn tell_the_queue_owner_the_current_item_is_fully_applied(&self, outcome: ItemOutcome) {
        if let Err(e) = self
            .tx_tell_the_queue_owner_the_current_item_is_fully_applied
            .unbounded_send(outcome)
        {
            leptos::logging::error!(
                "err_msg=page input queue owner is gone: {e}, method=ack, \
                 file=complex_state/page_input_queue/page_input_queue_executor_handle.rs"
            );
        }
    }
}
