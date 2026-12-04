//! Main for the page input executor: the one task that applies queued user input
//! to editors, strictly in capture order, one item in flight at a time.
//!
//! Spawned once from main, next to `batcher_handle::init`. It owns
//! `current_target`: the block id the next item applies to. `current_target` is
//! set when a caret placement completes and when a pointerdown item is applied,
//! and cleared on QueueWentIdle, so a stale target cannot outlive a burst.
//!
//! `TRACE_PAGE_INPUT` logs one line per item: seq, kind, the target (physical or
//! inherited), the outcome, and the milliseconds since capture.
//!
//! Every wait here has a timeout and a log line. There is no other polling or
//! retry-by-animation-frame loop anywhere in the app; focus verification is the
//! one frame-based wait and it is capped.

use std::time::Duration;

use leptos::prelude::{GetUntracked, Set};

use crate::complex_state::page_input_queue::editor_handle::EditorHandle;
use crate::complex_state::page_input_queue::editor_handles_registry::{
    plexget_editor_handle, plexget_editor_handle_by_editor_id, wait_for_editor_handle,
};
use crate::complex_state::page_input_queue::page_input_queue_executor_handle::ExecutorHandle;
use crate::complex_state::page_input_queue::page_input_queue_main::plexget_page_input_queue_caller_handle;
use crate::complex_state::page_input_queue::queued_input::{
    CaretDestination, ExecutorMessage, ItemOutcome, QueuedInput, now_ms,
};
use crate::page_input_executor::apply_typed_text_to_the_target_editor::apply_typed_text_to_the_target_editor;
use crate::page_input_executor::decide_and_apply_one_key_press_on_the_target_editor::{
    KeyPressOutcome, decide_and_apply_one_key_press_on_the_target_editor,
};
use crate::page_input_executor::place_caret_in_block_once_its_editor_is_ready::{
    PlaceCaretResult, place_caret_in_block_once_its_editor_is_ready,
    run_on_next_animation_frame,
};
use crate::page_input_executor::reconcile_editor_text_with_content_when_content_changed_from_outside::{
    ReconcileOutcome, reconcile_editor_text_with_content_when_content_changed_from_outside,
};

pub const EDITOR_READY_TIMEOUT_MS: u64 = 2000;
pub const STRUCTURAL_DESTINATION_TIMEOUT_MS: u64 = 1000;
pub const EDITING_LOCK_MAX_WAIT_MS: u64 = 5000;
pub const FOCUS_VERIFY_MAX_FRAMES: u32 = 5;
pub const RECONCILE_MAX_ATTEMPTS: u32 = 5;

/// Log one line per item. Off by default; flip to true when tracing a burst.
pub const TRACE_PAGE_INPUT: bool = false;

pub async fn run_executor(mut executor_handle: ExecutorHandle) {
    let mut current_target: Option<String> = None;
    let mut pending: Option<ExecutorMessage> = None;

    loop {
        let message = match pending.take() {
            Some(m) => m,
            None => match executor_handle.receive_next_message().await {
                Some(m) => m,
                None => {
                    leptos::logging::error!(
                        "err_msg=page input queue owner is gone, method=run_executor, \
                         file=page_input_executor/main_for_applying_queued_page_input_in_order.rs"
                    );
                    return;
                }
            },
        };

        match message {
            ExecutorMessage::ApplyThisItem(item) => {
                let outcome =
                    apply_one_item(&item, &mut current_target, &mut executor_handle).await;

                // A structural item's reply was consumed and applied inside
                // await_structural_destination. Anything left here belongs to a
                // non-structural item (a typed character, a pointerdown) and
                // runs now, before the ack. Anything else goes back to the outer
                // loop.
                loop {
                    match executor_handle.try_receive_next_message() {
                        Some(ExecutorMessage::CaretDestinationForTheItemThatIsInFlight(d)) => {
                            apply_caret_destination(&d, &mut current_target).await;
                        }
                        Some(other) => {
                            pending = Some(other);
                            break;
                        }
                        None => break,
                    }
                }

                executor_handle.tell_the_queue_owner_the_current_item_is_fully_applied(outcome);
            }
            ExecutorMessage::CaretDestinationForTheItemThatIsInFlight(destination) => {
                apply_caret_destination(&destination, &mut current_target).await;
            }
            ExecutorMessage::QueueWentIdle => {
                current_target = None;
            }
        }
    }
}

async fn apply_one_item(
    item: &QueuedInput,
    current_target: &mut Option<String>,
    executor_handle: &mut ExecutorHandle,
) -> ItemOutcome {
    let started = now_ms();

    let outcome = match item {
        QueuedInput::PlaceCaret {
            block_id, place, ..
        } => match place_caret_in_block_once_its_editor_is_ready(block_id, *place).await {
            PlaceCaretResult::Placed => {
                *current_target = Some(block_id.clone());
                ItemOutcome::Finished
            }
            PlaceCaretResult::TargetEditorNeverBecameReady => {
                ItemOutcome::FailedAndQueuedInputShouldBeDropped
            }
        },

        QueuedInput::ReconcileBlockWithContent {
            block_id,
            attempts_so_far,
            ..
        } => apply_reconcile(block_id, *attempts_so_far).await,

        QueuedInput::TypedText {
            physical_editor_id,
            text,
            ..
        } => match resolve_target_block_id(current_target, physical_editor_id) {
            Some(block_id) => match wait_for_target_handle("typed_text", &block_id).await {
                Some(handle) => {
                    if wait_while_editing_is_locked(&handle.block_id).await {
                        apply_typed_text_to_the_target_editor(&handle, text)
                    } else {
                        ItemOutcome::Finished
                    }
                }
                None => ItemOutcome::FailedAndQueuedInputShouldBeDropped,
            },
            None => drop_for_missing_target("typed_text", physical_editor_id),
        },

        QueuedInput::KeyPress {
            physical_editor_id,
            key,
            modifiers,
            ..
        } => match resolve_target_block_id(current_target, physical_editor_id) {
            Some(block_id) => match wait_for_target_handle("key_press", &block_id).await {
                Some(handle) => {
                    if !wait_while_editing_is_locked(&handle.block_id).await {
                        ItemOutcome::Finished
                    } else {
                        let (outcome, item_outcome) =
                            decide_and_apply_one_key_press_on_the_target_editor(
                                &handle, key, *modifiers,
                            );
                        match outcome {
                            KeyPressOutcome::Finished => item_outcome,
                            KeyPressOutcome::RunThisIntent(intent) => {
                                *current_target = Some(handle.block_id.clone());
                                // The block may unmount between the lookup and
                                // this call. Re-check that the registry still
                                // holds this exact handle before calling into it.
                                let still_mine = plexget_editor_handle(&handle.block_id)
                                    .map(|current| std::sync::Arc::ptr_eq(&current, &handle))
                                    .unwrap_or(false);
                                if still_mine {
                                    handle.run_intent(intent.clone());
                                    // The item is not finished until the
                                    // destination arrives or the timeout fires.
                                    if let Some(destination) = await_structural_destination(
                                        executor_handle,
                                        &handle.block_id,
                                        &intent,
                                    )
                                    .await
                                    {
                                        apply_caret_destination(&destination, current_target).await;
                                    }
                                } else {
                                    leptos::logging::warn!(
                                        "page input executor: block {} unmounted before its \
                                         intent could run; dropping the intent",
                                        handle.block_id
                                    );
                                }
                                ItemOutcome::Finished
                            }
                        }
                    }
                }
                None => ItemOutcome::FailedAndQueuedInputShouldBeDropped,
            },
            None => drop_for_missing_target("key_press", physical_editor_id),
        },

        QueuedInput::UserPointedAtEditor {
            physical_editor_id, ..
        } => apply_user_pointed_at_editor(physical_editor_id, current_target).await,

        QueuedInput::EditorReportedText {
            physical_editor_id,
            text,
            caret,
            ..
        } => match resolve_target_block_id(current_target, physical_editor_id) {
            Some(block_id) => match wait_for_target_handle("editor_reported_text", &block_id).await
            {
                Some(handle) => {
                    if !wait_while_editing_is_locked(&handle.block_id).await {
                        ItemOutcome::Finished
                    } else {
                        apply_editor_reported_text(&handle, text, *caret)
                    }
                }
                None => ItemOutcome::FailedAndQueuedInputShouldBeDropped,
            },
            None => drop_for_missing_target("editor_reported_text", physical_editor_id),
        },
    };

    if TRACE_PAGE_INPUT {
        leptos::logging::log!(
            "[page input] seq={} kind={} target={:?} outcome={:?} ms_since_capture={}",
            item.seq(),
            item.kind_name(),
            current_target,
            outcome,
            now_ms() - started
        );
    }
    outcome
}

/// The target rule: `current_target` when set, otherwise the block the editor
/// the input physically happened in belongs to. Never a third choice, and never
/// "some other editor that happens to be mounted" — applying input to the wrong
/// block is the bug, not the fallback.
fn resolve_target_block_id(
    current_target: &Option<String>,
    physical_editor_id: &str,
) -> Option<String> {
    if let Some(block_id) = current_target {
        return Some(block_id.clone());
    }
    plexget_editor_handle_by_editor_id(physical_editor_id).map(|h| h.block_id.clone())
}

/// Wait for that block's editor, then apply. A block that never mounts is a
/// failure: the queue drops the rest and the user is told, rather than the
/// characters landing somewhere they were not typed.
async fn wait_for_target_handle(
    kind: &str,
    block_id: &str,
) -> Option<std::sync::Arc<EditorHandle>> {
    match wait_for_editor_handle(block_id, Duration::from_millis(EDITOR_READY_TIMEOUT_MS)).await {
        Some(handle) => Some(handle),
        None => {
            leptos::logging::error!(
                "page input executor: block {block_id} never registered its editor within \
                 {EDITOR_READY_TIMEOUT_MS} ms while applying {kind}"
            );
            crate::leptos_components::small_components::popup::show_popup(format!(
                "Typing could not be delivered: the block it was meant for never became ready. \
                 The rest of what you typed in that burst was dropped."
            ));
            None
        }
    }
}

fn drop_for_missing_target(kind: &str, physical_editor_id: &str) -> ItemOutcome {
    leptos::logging::error!(
        "page input executor: {kind} for editor {physical_editor_id} has no reachable block; \
         dropping it and everything queued behind it"
    );
    crate::leptos_components::small_components::popup::show_popup(format!(
        "Typing could not be delivered: the block it was typed in is gone. The rest of what you \
         typed in that burst was dropped."
    ));
    ItemOutcome::FailedAndQueuedInputShouldBeDropped
}

/// Waits while an incoming letter is being merged into the open page. Typed text,
/// keys and structural intents wait (this is what stops keystrokes being
/// silently dropped during a merge); caret placement and reconcile do not,
/// because remote merges push their text while locked.
async fn wait_while_editing_is_locked(block_id: &str) -> bool {
    let started = now_ms();
    while crate::complex_state::editing_lock::plexget_editing_locked_untracked() {
        if now_ms() - started >= EDITING_LOCK_MAX_WAIT_MS as f64 {
            leptos::logging::error!(
                "page input executor: block {block_id} waited {EDITING_LOCK_MAX_WAIT_MS} ms for \
                 the editing lock; applying anyway"
            );
            return true;
        }
        gloo_timers::future::TimeoutFuture::new(16).await;
    }
    true
}

/// The structural item is not finished until its caret destination arrives.
/// Timeout counts as "stay" and logs the block and intent.
async fn await_structural_destination(
    executor_handle: &mut ExecutorHandle,
    block_id: &str,
    intent: &crate::markdown_conversion::keys::Intent,
) -> Option<CaretDestination> {
    let timeout = gloo_timers::future::TimeoutFuture::new(STRUCTURAL_DESTINATION_TIMEOUT_MS as u32);
    futures_util::pin_mut!(timeout);
    loop {
        let next = executor_handle.receive_next_message();
        futures_util::pin_mut!(next);
        match futures_util::future::select(next, &mut timeout).await {
            futures_util::future::Either::Left((
                Some(ExecutorMessage::CaretDestinationForTheItemThatIsInFlight(destination)),
                _,
            )) => return Some(destination),
            futures_util::future::Either::Left((Some(other), _)) => {
                // A captured item cannot arrive here while the owner is busy,
                // so anything else is a stray. Report and keep waiting.
                leptos::logging::warn!(
                    "page input executor: unexpected message while waiting for the destination \
                     of {intent:?} on block {block_id}: {}",
                    match other {
                        ExecutorMessage::ApplyThisItem(_) => "ApplyThisItem",
                        ExecutorMessage::QueueWentIdle => "QueueWentIdle",
                        ExecutorMessage::CaretDestinationForTheItemThatIsInFlight(_) =>
                            "CaretDestination",
                    }
                );
            }
            futures_util::future::Either::Left((None, _)) => {
                leptos::logging::error!(
                    "err_msg=queue owner is gone while waiting for a caret destination, \
                     method=await_structural_destination, \
                     file=page_input_executor/main_for_applying_queued_page_input_in_order.rs"
                );
                return None;
            }
            futures_util::future::Either::Right(_) => {
                leptos::logging::warn!(
                    "page input executor: block {block_id} did not answer with a caret \
                     destination for {intent:?} within {STRUCTURAL_DESTINATION_TIMEOUT_MS} ms; \
                     leaving the caret where it is"
                );
                return None;
            }
        }
    }
}

async fn apply_caret_destination(
    destination: &CaretDestination,
    current_target: &mut Option<String>,
) {
    match destination {
        CaretDestination::PlaceCaretAt { block_id, place } => {
            if place_caret_in_block_once_its_editor_is_ready(block_id, *place).await
                == PlaceCaretResult::Placed
            {
                *current_target = Some(block_id.clone());
            }
        }
        CaretDestination::StayWhereYouAre => {}
    }
}

/// The editor committed text on its own. This is the one item that carries the
/// editor's text INTO the app, so it writes the mirror and the last-reported
/// mark and inserts nothing. Doing the opposite — inserting the text — would
/// double a word the soft keyboard already typed.
///
/// On web the same commit also produced a "changes" event, so `on_edit` has
/// usually already moved the mirror and this is a no-op that only has to be
/// consistent. It still sets the mark, so a commit that beat its change event
/// here cannot make the reconcile rule push stale Rust text back.
fn apply_editor_reported_text(
    handle: &EditorHandle,
    text: &str,
    caret: usize,
) -> ItemOutcome {
    if let Err(e) = handle.set_last_text_reported_by_editor(text.to_string()) {
        leptos::logging::error!("{e}");
        return ItemOutcome::Finished;
    }
    if handle.content.get_untracked() != text {
        handle.content.set(text.to_string());
    }
    if TRACE_PAGE_INPUT {
        leptos::logging::log!(
            "[page input] editor reported {} chars in block {} with caret {}",
            text.encode_utf16().count(),
            handle.block_id,
            caret
        );
    }
    ItemOutcome::Finished
}

async fn apply_user_pointed_at_editor(
    physical_editor_id: &str,
    current_target: &mut Option<String>,
) -> ItemOutcome {
    let Some(handle) = plexget_editor_handle_by_editor_id(physical_editor_id) else {
        leptos::logging::error!(
            "page input executor: pointerdown for editor {physical_editor_id} which has no \
             block; dropping it and everything queued behind it"
        );
        return ItemOutcome::FailedAndQueuedInputShouldBeDropped;
    };
    *current_target = Some(handle.block_id.clone());
    // One frame, so the browser's own mousedown focus and selection work
    // finishes. Focusing before that interferes with CodeMirror's mouse handling,
    // and the selection is never touched here.
    run_on_next_animation_frame().await;
    if !handle.has_focus() {
        // A transition may have stolen focus from the click.
        handle.focus_keep_caret();
    }
    ItemOutcome::Finished
}

async fn apply_reconcile(block_id: &str, attempts_so_far: u32) -> ItemOutcome {
    let Some(handle) = plexget_editor_handle(block_id) else {
        // Block not mounted. The editor will pull the text from its content
        // signal when it mounts, so there is nothing to reconcile now.
        return ItemOutcome::Finished;
    };
    match reconcile_editor_text_with_content_when_content_changed_from_outside(&handle) {
        ReconcileOutcome::EditorIsAhead => {
            let next_attempt = attempts_so_far + 1;
            if next_attempt > RECONCILE_MAX_ATTEMPTS {
                let editor_text = handle.current_text();
                if let Err(e) = handle.set_last_text_reported_by_editor(editor_text.clone()) {
                    leptos::logging::error!("{e}");
                }
                handle.content.set(editor_text);
                leptos::logging::error!(
                    "page input executor: giving up reconciling block {block_id} after \
                     {RECONCILE_MAX_ATTEMPTS} attempts; the editor wins"
                );
            } else {
                match plexget_page_input_queue_caller_handle() {
                    Some(caller) => {
                        caller.push_reconcile_block_with_content(block_id.to_string(), next_attempt)
                    }
                    None => leptos::logging::error!(
                        "err_msg=page input queue is not initialized, method=apply_reconcile, \
                         file=page_input_executor/main_for_applying_queued_page_input_in_order.rs"
                    ),
                }
            }
            ItemOutcome::Finished
        }
        _ => ItemOutcome::Finished,
    }
}

/// Reconcile before any input is applied, and report the case where the editor
/// has text of its own. Public because the two `apply_*` files call it.
pub fn reconcile_before_input(handle: &EditorHandle, what: &str) {
    match reconcile_editor_text_with_content_when_content_changed_from_outside(handle) {
        ReconcileOutcome::EditorIsAhead => {
            leptos::logging::warn!(
                "page input executor: block {} had unreported text before {what}; the editor's \
                 text wins and the input is applied to it",
                handle.block_id
            );
        }
        ReconcileOutcome::Failed => {
            leptos::logging::error!(
                "page input executor: reconcile failed for block {} before {what}",
                handle.block_id
            );
        }
        _ => {}
    }
}
