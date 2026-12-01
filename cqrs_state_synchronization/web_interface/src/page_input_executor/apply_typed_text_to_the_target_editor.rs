//! Apply one typed character to its target editor.
//!
//! Target rule: the item applies to `current_target` when that is set, otherwise
//! to the editor the character physically happened in. A character is never
//! applied to a block the queue did not choose.
//!
//! Reconcile before inserting. If the editor has unreported text of its own, the
//! reconcile rule says do not overwrite it; but a typed character still has to
//! land somewhere, so it is inserted at the editor's own selection and a warning
//! names the block. That is the only place the two rules can disagree, and the
//! editor wins.

use crate::complex_state::page_input_queue::editor_handle::EditorHandle;
use crate::complex_state::page_input_queue::queued_input::ItemOutcome;
use crate::page_input_executor::main_for_applying_queued_page_input_in_order::{
    TRACE_PAGE_INPUT, reconcile_before_input,
};

pub fn apply_typed_text_to_the_target_editor(handle: &EditorHandle, text: &str) -> ItemOutcome {
    reconcile_before_input(handle, "typed_text");
    if TRACE_PAGE_INPUT {
        leptos::logging::log!(
            "[page input] inserting {:?} into editor {} (block {})",
            text,
            handle.editor_id,
            handle.block_id
        );
    }
    handle.insert_text_at_selection(text);
    ItemOutcome::Finished
}
