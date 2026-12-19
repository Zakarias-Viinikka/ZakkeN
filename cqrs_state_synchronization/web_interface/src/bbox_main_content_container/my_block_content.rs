//! Thin adapter: takes the drag-reorder black box's `BlockRenderInput` and renders the
//! markdown converter. All editing, key and caret logic lives in `markdown_conversion/` and
//! the callbacks in `leptos_components/main_content/callbacks/`.
//! The one thing added here: when the editor reports the caret moved, write it into the
//! container's `last_edit` (this file knows the block id, the editor does not need to).
//!
//! Group rows: the group_start renders the hide/show button to the left of the
//! editor; the group_end renders a non-editable bottom edge instead of an editor.
//! The row's kind never changes after creation, so it is read once at mount —
//! anything reactive here would remount the editor on every keystroke and drop
//! the user's focus.
use super::main_for_group_actions::main_for_toggling_group_hidden;
use super::marker_state::MarkerState;
use super::shared_internally::LastEditInfo;
use crate::bbox_main_content_container::BlockRenderInput;
use crate::complex_state::BlockInputEvent;
use crate::group_structure::{RowKind, kind_of};
use crate::markdown_conversion::MarkdownConversion;
use crate::markdown_conversion::main_for_on_link_click::main_on_link_click;
use crate::page_state::OpenPages;
use leptos::prelude::*;

#[component]
pub fn MyBlockContent(
    block: BlockRenderInput,
    on_input: Callback<BlockInputEvent>,
    on_delete_request: Callback<String>,
    on_merge_with_above: Callback<(String, String)>,
    on_split: Callback<(String, String, String)>,
    on_navigate: Callback<(String, bool)>,
    last_edit: RwSignal<LastEditInfo>,
    marker_state: MarkerState,
) -> impl IntoView {
    let ghost = block.ghost;
    let ghost_signal = Signal::derive(move || ghost.get());
    let placeholder = if block.is_title { "Untitled" } else { "" }.to_string();
    let on_link_click = Callback::new(move |(command, rest): (String, String)| {
        main_on_link_click(&command, &rest);
    });
    let block_id_for_overlay = block.block_id.clone();
    // Recomputed whenever either marker moves or the page's blocks change: the
    // selection is derived from document order, which a drag can change.
    let marker_overlay =
        Signal::derive(move || marker_state.overlay_for_block(&block_id_for_overlay));

    let block_id_for_caret = block.block_id.clone();
    let on_caret_moved = Callback::new(move |pos: usize| {
        last_edit.set(LastEditInfo {
            block_id: block_id_for_caret.clone(),
            position_last_selected: pos,
        });
    });

    let kind_at_mount = {
        let rows = marker_state.blocks.get_untracked();
        rows.iter()
            .find(|b| b.block_id == block.block_id)
            .map(kind_of)
            .unwrap_or(RowKind::Text)
    };

    let editor = view! {
        <MarkdownConversion
            block_id=block.block_id.to_string()
            content=block.content.clone()
            on_input=on_input
            on_delete_request=on_delete_request
            on_merge_with_above=on_merge_with_above
            on_split=on_split
            on_navigate=on_navigate
            is_title=block.is_title
            ghost=ghost_signal
            placeholder=placeholder
            on_link_click=on_link_click
            on_caret_moved=on_caret_moved
            marker_overlay=marker_overlay
            class="ps-content"
        />
    };

    match kind_at_mount {
        RowKind::GroupEnd { .. } => view! { <div class="ps-group-end"></div> }.into_any(),
        RowKind::GroupStart { .. } => {
            let open = expect_context::<OpenPages>();
            let block_id_for_toggle = block.block_id.to_string();
            let block_id_for_label = block.block_id.to_string();
            // Derived from the row's meta so a remote hide/show toggle moves the
            // label too. Only the button text is reactive; the editor is not
            // remounted.
            let hidden_label = Signal::derive(move || {
                let rows = marker_state.blocks.get();
                rows.iter()
                    .find(|b| b.block_id == block_id_for_label)
                    .map(|b| match kind_of(b) {
                        RowKind::GroupStart { hide_group, .. } => hide_group,
                        _ => false,
                    })
                    .unwrap_or(false)
            });
            let on_toggle = Callback::new(move |_: web_sys::MouseEvent| {
                let currently_hidden = hidden_label.get_untracked();
                main_for_toggling_group_hidden(open, block_id_for_toggle.clone(), currently_hidden);
            });
            view! {
                <div class="ps-group-header">
                    <button class="ps-group-toggle" on:click=move |e| on_toggle.run(e)>
                        {move || if hidden_label.get() { "show" } else { "hide" }}
                    </button>
                    {editor}
                </div>
            }
            .into_any()
        }
        RowKind::Text => editor.into_any(),
    }
}
