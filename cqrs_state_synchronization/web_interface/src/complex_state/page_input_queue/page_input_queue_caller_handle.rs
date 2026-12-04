//! `CallerHandle`: what every caller of the page input queue carries. Cheap to
//! clone, cheap to pass around, holds one sender and nothing else.
//!
//! Callers only ever say "here is a thing the user did" or "put the caret
//! here". They never see the queue, the owner, or the executor. What the handle
//! does with the message is entirely below their awareness.
//!
//! The `push_place_caret` / `push_stay_where_you_are` pair is the structural
//! reply path. A structural callback (on_split, on_navigate, ...) ends with
//! exactly one of them; the queue owner forwards it straight to the executor as
//! the answer to the item that is currently in flight, so it is never queued
//! behind the typed characters that follow it.
//!
//! Every push stamps a `seq` and a capture time. They exist so a trace line can
//! say "item 412 typed_text took 87ms", which is the only way to tell an item
//! that was slow from one that was applied to the wrong target.

use std::sync::atomic::{AtomicU64, Ordering};

use futures_channel::mpsc::UnboundedSender;

use super::queued_input::{CaretPlace, InputToTheQueueOwner, KeyModifiers, QueuedInput, now_ms};

static NEXT_SEQ: AtomicU64 = AtomicU64::new(1);

fn next_seq() -> u64 {
    NEXT_SEQ.fetch_add(1, Ordering::Relaxed)
}

#[derive(Clone)]
pub struct CallerHandle {
    pub(crate) tx_give_input_to_the_queue_owner_so_the_executor_applies_it_in_order:
        UnboundedSender<InputToTheQueueOwner>,
}

impl CallerHandle {
    pub(crate) fn new(
        tx_give_input_to_the_queue_owner_so_the_executor_applies_it_in_order: UnboundedSender<
            InputToTheQueueOwner,
        >,
    ) -> Self {
        Self {
            tx_give_input_to_the_queue_owner_so_the_executor_applies_it_in_order,
        }
    }

    pub fn push_typed_text(&self, physical_editor_id: String, text: String) {
        self.send(InputToTheQueueOwner::Input(QueuedInput::TypedText {
            seq: next_seq(),
            captured_at: now_ms(),
            physical_editor_id,
            text,
        }));
    }

    pub fn push_key_press(&self, physical_editor_id: String, key: String, modifiers: KeyModifiers) {
        self.send(InputToTheQueueOwner::Input(QueuedInput::KeyPress {
            seq: next_seq(),
            captured_at: now_ms(),
            physical_editor_id,
            key,
            modifiers,
        }));
    }

    /// The editor committed text on its own and the app's copy has to catch
    /// up. Opposite direction to `push_reconcile_block_with_content`.
    pub fn push_editor_reported_text(
        &self,
        physical_editor_id: String,
        text: String,
        caret: usize,
    ) {
        self.send(InputToTheQueueOwner::Input(
            QueuedInput::EditorReportedText {
                seq: next_seq(),
                captured_at: now_ms(),
                physical_editor_id,
                text,
                caret,
            },
        ));
    }

    pub fn push_user_pointed_at_editor(&self, physical_editor_id: String) {
        self.send(InputToTheQueueOwner::Input(
            QueuedInput::UserPointedAtEditor {
                seq: next_seq(),
                captured_at: now_ms(),
                physical_editor_id,
            },
        ));
    }

    pub fn push_place_caret(&self, block_id: String, place: CaretPlace) {
        self.send(InputToTheQueueOwner::Input(QueuedInput::PlaceCaret {
            seq: next_seq(),
            captured_at: now_ms(),
            block_id,
            place,
        }));
    }

    /// "No caret change" — the structural callback's other legal ending.
    pub fn push_stay_where_you_are(&self) {
        self.send(InputToTheQueueOwner::StayWhereYouAre);
    }

    pub fn push_reconcile_block_with_content(&self, block_id: String, attempts_so_far: u32) {
        self.send(InputToTheQueueOwner::Input(
            QueuedInput::ReconcileBlockWithContent {
                seq: next_seq(),
                captured_at: now_ms(),
                block_id,
                attempts_so_far,
            },
        ));
    }

    fn send(&self, message: InputToTheQueueOwner) {
        if let Err(e) = self
            .tx_give_input_to_the_queue_owner_so_the_executor_applies_it_in_order
            .unbounded_send(message)
        {
            leptos::logging::error!(
                "err_msg=page input queue owner is gone: {e}, method=send, \
                 file=complex_state/page_input_queue/page_input_queue_caller_handle.rs"
            );
        }
    }
}
