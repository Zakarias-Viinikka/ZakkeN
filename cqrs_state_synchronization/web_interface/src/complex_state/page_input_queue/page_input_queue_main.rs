//! Main entry for the page input queue: one owner task, two handles.
//!
//! Every piece of user input on the page goes through here, in capture order,
//! one item in flight at a time, and the executor in `page_input_executor/`
//! applies each item only once its target block's editor is ready. This file is
//! the caller pov: `spawn_task_and_get_handles()` and the global handle getter.
//!
//! Who touches this:
//! - `main.rs` (next to `batcher_handle::init`): calls
//!   `spawn_task_and_get_handles()`, stores the caller handle with
//!   `plexset_page_input_queue_caller_handle`, and spawns the executor with the
//!   executor handle.
//! - `complex_state/page_input_queue/focus.rs` (`at_start`, `at_end`,
//!   `at_pos`, `stay`): reads the caller handle with
//!   `plexget_page_input_queue_caller_handle` and pushes a caret destination.
//!   Every structural callback and the link insert path call these.
//! - `markdown_conversion/main_for_turning_raw_browser_input_into_queued_page_input.rs`
//!   (the builder): reads the caller handle and turns each captured RawInput
//!   into a queued item. Runs once at app start, after the handle is stored.
//! - `markdown_conversion/markdown_conversion.rs` (the reconcile trigger Effect):
//!   reads the caller handle and pushes
//!   `push_reconcile_block_with_content` when `content` changed from outside the
//!   editor.
//! - The owner task (`task_that_owns_the_page_input_queue.rs`) and the executor
//!   (`page_input_executor/main_for_applying_queued_page_input_in_order.rs`) are
//!   the two consumers. The editor handle registry is documented in its own file
//!   (`editor_handles_registry.rs`).

use std::sync::OnceLock;

use futures_channel::mpsc::unbounded;
use leptos::task::spawn_local;

use super::page_input_queue_caller_handle::CallerHandle;
use super::page_input_queue_executor_handle::ExecutorHandle;
use super::task_that_owns_the_page_input_queue::run_owner_task;

static CALLER_HANDLE: OnceLock<CallerHandle> = OnceLock::new();

/// Spawns the queue owner and returns the two handles. Main never touches a
/// channel: both are made here.
pub fn spawn_task_and_get_handles() -> (CallerHandle, ExecutorHandle) {
    let (tx_give_input_to_the_queue_owner_so_the_executor_applies_it_in_order, rx_input) =
        unbounded();
    let (
        tx_send_items_to_the_executor,
        rx_receive_messages_from_the_queue_owner_one_item_at_a_time,
    ) = unbounded();
    let (tx_tell_the_queue_owner_the_current_item_is_fully_applied, rx_receive_the_executors_ack) =
        unbounded();

    spawn_local(run_owner_task(
        rx_input,
        tx_send_items_to_the_executor,
        rx_receive_the_executors_ack,
    ));

    (
        CallerHandle::new(tx_give_input_to_the_queue_owner_so_the_executor_applies_it_in_order),
        ExecutorHandle::new(
            rx_receive_messages_from_the_queue_owner_one_item_at_a_time,
            tx_tell_the_queue_owner_the_current_item_is_fully_applied,
        ),
    )
}

/// Stores the caller handle for the whole app. Called once from main.
pub fn plexset_page_input_queue_caller_handle(handle: CallerHandle) {
    if CALLER_HANDLE.set(handle).is_err() {
        leptos::logging::error!(
            "err_msg=page input queue caller handle was set twice, \
             method=plexset_page_input_queue_caller_handle, \
             file=complex_state/page_input_queue/page_input_queue_main.rs"
        );
    }
}

pub fn plexget_page_input_queue_caller_handle() -> Option<&'static CallerHandle> {
    CALLER_HANDLE.get()
}
