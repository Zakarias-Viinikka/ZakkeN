//! Caller pov: ask for a caret in a block. Moved here from
//! `complex_state/caret/` when caret placement became a queue item, so callers
//! (`focus::at_end(...)`) are unchanged.
//!
//! These only push a `PlaceCaret` through the page input queue's caller handle.
//! The queue owner forwards it to the executor as the caret destination of the
//! item currently in flight, or (when nothing is in flight) queues it as a
//! normal item. `stay()` is the "no caret change" answer.
//!
//! Every structural callback has to end with exactly one of these. A forgotten
//! path leaves the executor waiting for a destination until
//! `STRUCTURAL_DESTINATION_TIMEOUT_MS` and accounts for a real freeze of input.

use super::page_input_queue_main::plexget_page_input_queue_caller_handle;
use super::queued_input::CaretPlace;

pub fn at_end(block_id: String) {
    push(block_id, CaretPlace::End);
}

pub fn at_start(block_id: String) {
    push(block_id, CaretPlace::Start);
}

/// `utf16_pos` is a UTF-16 code unit offset, which is what the editor uses.
pub fn at_pos(block_id: String, utf16_pos: usize) {
    push(block_id, CaretPlace::At(utf16_pos));
}

/// "Leave the caret where it is." The other legal ending for a structural
/// callback.
pub fn stay() {
    match plexget_page_input_queue_caller_handle() {
        Some(handle) => handle.push_stay_where_you_are(),
        None => leptos::logging::error!(
            "err_msg=page input queue is not initialized, method=stay, \
             file=complex_state/page_input_queue/focus.rs"
        ),
    }
}

fn push(block_id: String, place: CaretPlace) {
    match plexget_page_input_queue_caller_handle() {
        Some(handle) => handle.push_place_caret(block_id, place),
        None => leptos::logging::error!(
            "err_msg=page input queue is not initialized, method=push, \
             file=complex_state/page_input_queue/focus.rs"
        ),
    }
}
