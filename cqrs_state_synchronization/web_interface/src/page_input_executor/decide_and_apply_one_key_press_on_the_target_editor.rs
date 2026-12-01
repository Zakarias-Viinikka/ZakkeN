//! Apply one queued key press to its target editor.
//!
//! Order matters and is the whole point of this file: reconcile, then snapshot,
//! then decide against that snapshot. `keys::decide` is never called at capture
//! time, because the state it acts on is the state the key will land in.
//!
//! - Autocomplete open and the key is Enter/ArrowUp/ArrowDown: replay it, so the
//!   popup keeps its keys.
//! - `decide` says None: replay, CM's own command does the default (moving one
//!   character, Home/End, backspace mid-text, ...).
//! - `EnterWithoutSplit`: it is not consumed, so CM inserts the newline itself.
//!   The handle's enter flag is set around the replay so the resulting edit
//!   carries `was_enter`, and cleared unconditionally afterwards.
//! - A structural intent: `run_intent`, and the item is not finished until the
//!   caret destination arrives.

use crate::complex_state::page_input_queue::editor_handle::EditorHandle;
use crate::complex_state::page_input_queue::queued_input::{ItemOutcome, KeyModifiers};
use crate::markdown_conversion::keys::{self, Intent};
use crate::page_input_executor::main_for_applying_queued_page_input_in_order::reconcile_before_input;

/// What the executor has to do after the decision, if the decision is
/// structural. It is returned rather than acted on because awaiting the caret
/// destination needs the executor's own message receiver.
#[derive(Clone, Debug, PartialEq)]
pub enum KeyPressOutcome {
    Finished,
    RunThisIntent(Intent),
}

pub fn decide_and_apply_one_key_press_on_the_target_editor(
    handle: &EditorHandle,
    key: &str,
    modifiers: KeyModifiers,
) -> (KeyPressOutcome, ItemOutcome) {
    reconcile_before_input(handle, "key_press");

    let (anchor, head, doc_len, ranges) = handle.snapshot();
    let replay = |handle: &EditorHandle| {
        handle.replay_key(
            key,
            modifiers.shift,
            modifiers.ctrl,
            modifiers.alt,
            modifiers.meta,
        )
    };

    if handle.completion_open() && matches!(key, "Enter" | "ArrowUp" | "ArrowDown") {
        replay(handle);
        return (KeyPressOutcome::Finished, ItemOutcome::Finished);
    }

    let Some(decision) = keys::decide(key, anchor, head, doc_len, ranges, handle.is_title, || {
        handle.current_text()
    }) else {
        replay(handle);
        return (KeyPressOutcome::Finished, ItemOutcome::Finished);
    };

    match decision.intent {
        Intent::EnterWithoutSplit => {
            handle.set_was_enter(true);
            replay(handle);
            handle.set_was_enter(false);
            (KeyPressOutcome::Finished, ItemOutcome::Finished)
        }
        structural => (
            KeyPressOutcome::RunThisIntent(structural),
            ItemOutcome::Finished,
        ),
    }
}
