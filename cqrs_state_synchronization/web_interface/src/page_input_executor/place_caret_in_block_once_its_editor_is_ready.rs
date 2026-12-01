//! Apply one "put the caret in block X at place P" instruction.
//!
//! Waits for the block's EditorHandle with EDITOR_READY_TIMEOUT_MS — a timeout is
//! a failure per invariant 8, and the caller drops the queue. Reconciles first
//! (synchronously now, so the old "retry each frame until the text arrives" loop
//! is gone), then computes the offset, sets the selection, focuses, and verifies
//! focus for up to FOCUS_VERIFY_MAX_FRAMES frames before proceeding with a
//! warning (the window itself may be unfocused).
//!
//! Offsets are UTF-16. `At(n)` is clamped to the text length, with a log when it
//! had to be.

use std::time::Duration;

use wasm_bindgen::JsCast;
use wasm_bindgen::closure::Closure;

use crate::complex_state::page_input_queue::editor_handles_registry::wait_for_editor_handle;
use crate::complex_state::page_input_queue::queued_input::CaretPlace;
use crate::page_input_executor::main_for_applying_queued_page_input_in_order::{
    EDITOR_READY_TIMEOUT_MS, FOCUS_VERIFY_MAX_FRAMES,
};
use crate::page_input_executor::reconcile_editor_text_with_content_when_content_changed_from_outside::reconcile_editor_text_with_content_when_content_changed_from_outside;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PlaceCaretResult {
    Placed,
    /// The block's editor never became reachable.
    TargetEditorNeverBecameReady,
}

pub async fn place_caret_in_block_once_its_editor_is_ready(
    block_id: &str,
    place: CaretPlace,
) -> PlaceCaretResult {
    let Some(handle) =
        wait_for_editor_handle(block_id, Duration::from_millis(EDITOR_READY_TIMEOUT_MS)).await
    else {
        leptos::logging::error!(
            "page input executor: block {block_id} never registered its editor within \
             {EDITOR_READY_TIMEOUT_MS} ms; the caret was not placed"
        );
        return PlaceCaretResult::TargetEditorNeverBecameReady;
    };

    match reconcile_editor_text_with_content_when_content_changed_from_outside(&handle) {
        crate::page_input_executor::reconcile_editor_text_with_content_when_content_changed_from_outside::ReconcileOutcome::EditorIsAhead => {
            leptos::logging::error!(
                "page input executor: block {block_id} had unreported text before a caret \
                 placement; placing the caret against the editor's own text"
            );
        }
        crate::page_input_executor::reconcile_editor_text_with_content_when_content_changed_from_outside::ReconcileOutcome::Failed => {
            leptos::logging::error!(
                "page input executor: reconcile failed for block {block_id} before placing \
                 the caret"
            );
        }
        _ => {}
    }

    let text = handle.current_text();
    let len = text.encode_utf16().count();
    let pos = match place {
        CaretPlace::Start => 0,
        CaretPlace::End => len,
        CaretPlace::At(n) => {
            let clamped = n.min(len);
            if clamped != n {
                leptos::logging::warn!(
                    "page input executor: caret offset {n} is beyond block {block_id} (len \
                     {len}); clamped"
                );
            }
            clamped
        }
    };

    handle.set_selection(pos, pos);
    handle.focus_keep_caret();

    let mut frames = 0;
    while !handle.has_focus() && frames < FOCUS_VERIFY_MAX_FRAMES {
        frames += 1;
        run_on_next_animation_frame().await;
    }
    if !handle.has_focus() {
        leptos::logging::warn!(
            "page input executor: block {block_id} still had no focus after \
             {FOCUS_VERIFY_MAX_FRAMES} frames; the window may not be focused"
        );
    }

    PlaceCaretResult::Placed
}

/// Resolves on the next animation frame. The only frame-based wait in the
/// executor besides the focus check above; nothing else polls by frame.
pub async fn run_on_next_animation_frame() {
    let (tx, rx) = futures_channel::oneshot::channel();
    let Some(window) = web_sys::window() else {
        return;
    };
    let mut tx = Some(tx);
    let cb = Closure::once_into_js(move || {
        if let Some(tx) = tx.take() {
            let _ = tx.send(());
        }
    });
    let _ = window.request_animation_frame(cb.unchecked_ref());
    let _ = rx.await;
}
