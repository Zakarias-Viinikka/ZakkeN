//! What the marker menu does once both markers are placed: copy, cut, delete.
//!
//! Every one of these edits block text through the same path as any other
//! edit — `get_diff` -> `push_edit` -> update `page.blocks` — so the editors
//! follow the change through the reconcile rule and nothing writes into an
//! editor directly. Removing whole blocks in the middle of the selection goes
//! through `db::ui_ops::delete_block`, the same call Backspace-in-an-empty-block
//! uses.
//!
//! A marker is a position in a block's text, so a selection can span blocks.
//! That is the whole point of deriving it from cascade order instead of using
//! the browser's own selection: each block is its own CodeMirror with its own
//! document, and a CodeMirror selection does not reach outside one document.
use leptos::prelude::*;
use leptos::task::spawn_local;
use wasm_bindgen_futures::JsFuture;

use crate::complex_state::{Block, batcher_handle, focus};
use crate::db::cached_ids::current_session_id;
use crate::leptos_components::small_components::popup::{
    PopupKind, show_error, show_popup, show_popup_as,
};
use crate::markdown_conversion::keys::split_utf16;
use crate::page_state::OpenPages;

use super::marker_state::MarkerState;

/// Copy the selection and leave everything alone.
pub fn main_for_copying_selection(state: MarkerState) {
    let Some(text) = state.copy_text() else {
        show_popup("Nothing to copy: the two markers are in the same place.");
        return;
    };
    write_to_clipboard(text, "Selection copied");
}

/// Copy the selection, then remove it.
pub fn main_for_cutting_selection(open: OpenPages, state: MarkerState) {
    let Some(text) = state.copy_text() else {
        show_popup("Nothing to cut: the two markers are in the same place.");
        return;
    };
    write_to_clipboard(text, "Selection cut");
    remove_selection(open, state);
}

/// Remove the selection without touching the clipboard.
pub fn main_for_deleting_selection(open: OpenPages, state: MarkerState) {
    remove_selection(open, state);
}

/// Clipboard writes go through the async Clipboard API, which can be refused
/// (no permission, no focus, not a secure context). A refused write is not a
/// reason to skip a cut — the text is going away either way — so this reports
/// and returns. The popup goes up only once the write resolved: the promise can
/// still fail, and saying it worked before it did is worse than the wait.
fn write_to_clipboard(text: String, success_message: &'static str) {
    let Some(window) = web_sys::window() else {
        leptos::logging::error!(
            "err_msg=no window, method=write_to_clipboard, \
             file=bbox_drag_reorder_container/main_for_marker_actions.rs"
        );
        return;
    };
    let promise = window.navigator().clipboard().write_text(&text);
    spawn_local(async move {
        match JsFuture::from(promise).await {
            Ok(_) => show_popup_as(PopupKind::Success, success_message),
            Err(e) => {
                leptos::logging::error!(
                    "err_msg=clipboard write refused: {e:?}, method=write_to_clipboard, \
                     file=bbox_drag_reorder_container/main_for_marker_actions.rs"
                );
                show_error("Could not copy to the clipboard. The browser refused the write.");
            }
        }
    });
}

fn remove_selection(open: OpenPages, state: MarkerState) {
    let Some(segments) = state.selection_segments() else {
        show_popup("Nothing to remove: the two markers are in the same place.");
        return;
    };
    let (Some(start), Some(end)) = (segments.first(), segments.last()) else {
        return;
    };
    let start_block_id = start.block_id.clone();
    let end_block_id = end.block_id.clone();
    let start_from = start.from;
    let end_to = end.to;

    let Some((boss, page)) = open.page_and_boss_for_block(&start_block_id) else {
        leptos::logging::error!(
            "err_msg=no page/boss for block {start_block_id}, method=remove_selection, \
             file=bbox_drag_reorder_container/main_for_marker_actions.rs"
        );
        show_popup(format!(
            "could not remove: no open page has block {start_block_id}"
        ));
        focus::stay();
        return;
    };

    let rows: Vec<Block> = page.blocks.get_untracked();
    let Some(start_text) = text_of(&rows, &start_block_id) else {
        leptos::logging::error!(
            "err_msg=start block {start_block_id} is not in page.blocks, \
             method=remove_selection, \
             file=bbox_drag_reorder_container/main_for_marker_actions.rs"
        );
        focus::stay();
        return;
    };

    // One block: keep what is on either side of the selection and join it.
    if start_block_id == end_block_id {
        let (before, after) = split_utf16(&start_text, start_from, end_to);
        let new_text = format!("{before}{after}");
        push_text_edit(&boss, &page, &start_block_id, &start_text, &new_text);
        clear_markers(state);
        focus::at_pos(start_block_id, start_from);
        return;
    }

    let Some(end_text) = text_of(&rows, &end_block_id) else {
        leptos::logging::error!(
            "err_msg=end block {end_block_id} is not in page.blocks, \
             method=remove_selection, \
             file=bbox_drag_reorder_container/main_for_marker_actions.rs"
        );
        focus::stay();
        return;
    };

    // Across blocks: the first block keeps its part before the selection, the
    // last keeps its part after it, and everything strictly between them goes.
    // split_utf16 agrees on both ends with itself: (from, from).0 is the text
    // before `from`, and (to, to).1 is the text after `to`.
    let new_start = split_utf16(&start_text, start_from, start_from).0;
    let new_end = split_utf16(&end_text, end_to, end_to).1;
    push_text_edit(&boss, &page, &start_block_id, &start_text, &new_start);
    push_text_edit(&boss, &page, &end_block_id, &end_text, &new_end);

    // The title is never an endpoint (a marker cannot be placed in it), so it
    // can only be strictly between two markers if a marker sits before it,
    // which cannot happen. Skipping it anyway costs nothing and makes the
    // intent explicit: nothing here ever deletes the title.
    let removable: Vec<String> = segments
        .iter()
        .skip(1)
        .take(segments.len().saturating_sub(2))
        .map(|s| s.block_id.clone())
        .filter(|id| !rows.iter().any(|b| &b.block_id == id && b.is_title))
        .collect();

    let caret_block = start_block_id.clone();
    let caret_pos = start_from;
    let session_id = current_session_id();

    spawn_local(async move {
        for block_id in removable {
            if let Err(e) =
                crate::db::ui_ops::delete_block(boss.clone(), block_id.clone(), session_id.clone())
                    .await
            {
                leptos::logging::error!(
                    "err_msg=delete block {block_id} failed: {e:?}, \
                     method=remove_selection, \
                     file=bbox_drag_reorder_container/main_for_marker_actions.rs"
                );
                show_popup(format!(
                    "could not remove: deleting block {block_id} failed"
                ));
                focus::stay();
                return;
            }
            page.blocks.update(|rows| {
                rows.retain(|b| b.block_id != block_id);
            });
        }
        clear_markers(state);
        focus::at_pos(caret_block, caret_pos);
    });
}

fn text_of(rows: &[Block], block_id: &str) -> Option<String> {
    rows.iter()
        .find(|b| b.block_id == block_id)
        .map(|b| b.content.clone())
}

/// The one way block text changes here: diff, queue the edit, update the row.
/// The editor follows the row through the reconcile rule.
fn push_text_edit(
    boss: &std::sync::Arc<my_yrs_lib::BossOfYrs>,
    page: &crate::page_state::Page,
    block_id: &str,
    old_text: &str,
    new_text: &str,
) {
    // The block at one end of a cross-block selection often comes out of the
    // removal unchanged (deleting to the end of a block leaves the block that
    // starts the span alone). Sending an empty diff for it would be a letter
    // that says nothing.
    if old_text == new_text {
        return;
    }
    let diff = text_diff::diff_logic::get_diff(old_text, new_text);
    batcher_handle::push_edit(boss.clone(), block_id.to_string(), diff);
    let new_text = new_text.to_string();
    let block_id = block_id.to_string();
    page.blocks.update(|rows| {
        if let Some(b) = rows.iter_mut().find(|b| b.block_id == block_id) {
            b.content = new_text;
        }
    });
}

fn clear_markers(state: MarkerState) {
    state.marker1.set(None);
    state.marker2.set(None);
}
