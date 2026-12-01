//! The one-way reconcile rule. This is the ONLY way Rust text enters an editor.
//!
//! Push `content` into the editor only if BOTH hold:
//!   1. content != shared_last_text_reported_by_editor
//!      (someone outside the editor changed it), and
//!   2. the editor's current text == shared_last_text_reported_by_editor
//!      (the editor has not moved ahead on its own).
//!
//! If the editor is ahead — a native change such as IME composition that hasn't
//! been reported yet — do not overwrite it. Typed characters cannot be
//! recovered; remote text can. After a push, shared_last_text_reported_by_editor
//! becomes the pushed text, so the "changes" event the push would have produced
//! is not mistaken for a user edit.
//!
//! The caller re-queues on `EditorIsAhead` up to RECONCILE_MAX_ATTEMPTS, then
//! gives up with a loud log and lets the editor win.
//!
//! The shared lock is never held across a cm:: call. `on_edit` runs re-entrantly
//! inside the executor's dispatch when a replayed key or an inserted character
//! produces a "changes" event, and re-locking on the same thread would deadlock.

use leptos::prelude::GetUntracked;

use crate::complex_state::page_input_queue::editor_handle::EditorHandle;

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum ReconcileOutcome {
    /// content already equals the last reported text: nothing to do.
    AlreadyInSync,
    /// We pushed content into the editor.
    Pushed,
    /// The editor has unreported text of its own. The caller re-queues.
    EditorIsAhead,
    /// The shared text could not be read; the error was logged.
    Failed,
}

pub fn reconcile_editor_text_with_content_when_content_changed_from_outside(
    handle: &EditorHandle,
) -> ReconcileOutcome {
    let content_now = handle.content.get_untracked();
    let last_reported = match handle.last_text_reported_by_editor() {
        Ok(t) => t,
        Err(e) => {
            leptos::logging::error!("{e}");
            return ReconcileOutcome::Failed;
        }
    };
    if content_now == last_reported {
        return ReconcileOutcome::AlreadyInSync;
    }
    // Lock dropped above, before any cm:: call.
    let editor_text = handle.current_text();
    if editor_text != last_reported {
        return ReconcileOutcome::EditorIsAhead;
    }
    handle.set_text(&content_now);
    if let Err(e) = handle.set_last_text_reported_by_editor(content_now) {
        leptos::logging::error!("{e}");
        return ReconcileOutcome::Failed;
    }
    ReconcileOutcome::Pushed
}
