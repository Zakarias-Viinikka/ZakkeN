//! Backspace at position 0 of a non-empty block: merge it into the block above.
//!
//! Every return path ends with exactly one caret call (see on_split.rs for why),
//! and the focus call always comes after the rows have been updated, including
//! the paths that awaited a delete.
use leptos::prelude::*;
use leptos::task::spawn_local;

use crate::complex_state::{batcher_handle, focus};
use crate::db::cached_ids::current_session_id;
use crate::group_structure::{RowKind, kind_of, text_row_above};
use crate::leptos_components::small_components::popup::show_popup;
use crate::page_state::OpenPages;

pub fn install(open: OpenPages) -> Callback<(String, String)> {
    Callback::new(move |(block_id, current_text): (String, String)| {
        let Some(page) = open.page_for_block(&block_id) else {
            focus::stay();
            return;
        };
        let blocks = page.blocks.get_untracked();
        let Some(idx) = blocks.iter().position(|b| b.block_id == block_id) else {
            focus::stay();
            return;
        };
        if matches!(kind_of(&blocks[idx]), RowKind::GroupStart { .. }) {
            // Merging the group title into the block above would delete the
            // group_start row and with it the group. Like the page title:
            // nothing to merge into.
            focus::stay();
            return;
        }
        let Some(above_idx) = text_row_above(&blocks, idx) else {
            // Nothing above: the first block. Nothing to merge into.
            focus::stay();
            return;
        };
        let above = &blocks[above_idx];
        if above.is_title {
            // The title is not an ordinary block; it never absorbs a merge.
            focus::stay();
            return;
        }
        let above_id = above.block_id.clone();
        let above_content = above.content.clone();
        let Some(boss) = page.boss_of_yrs.get_untracked() else {
            leptos::logging::error!("on_merge_with_above: no boss for block {}", block_id);
            show_popup(format!("merge failed: no open page has block {block_id}"));
            focus::stay();
            return;
        };
        let session_id = current_session_id();

        spawn_local(async move {
            if above_content.is_empty() {
                delete_above_and_clear_row(boss, above_id, page, block_id, session_id, open).await;
                return;
            }
            append_into_above_and_delete_this(
                boss,
                above_id,
                above_content,
                block_id,
                current_text,
                page,
                session_id,
                open,
            )
            .await;
        });
    })
}

async fn delete_above_and_clear_row(
    boss: std::sync::Arc<my_yrs_lib::BossOfYrs>,
    above_id: String,
    page: crate::page_state::Page,
    block_id: String,
    session_id: String,
    open: crate::page_state::OpenPages,
) {
    if let Err(e) =
        crate::db::ui_ops::delete_block(boss, above_id.clone(), session_id.clone()).await
    {
        leptos::logging::error!("merge: delete empty above failed: {:?}", e);
        show_popup(format!("merge: delete empty above failed: {e:?}"));
        focus::stay();
        return;
    }
    page.blocks.update(|rows| {
        rows.retain(|b| b.block_id != above_id);
    });
    let _ = open;
    crate::bbox_main_content_container::main_for_removing_emptied_group(page, session_id);
    // The current block is still mounted and still focused, and its caret is
    // where the user left it. Nothing to move.
    let _ = block_id;
    focus::stay();
}

#[allow(clippy::too_many_arguments)]
async fn append_into_above_and_delete_this(
    boss: std::sync::Arc<my_yrs_lib::BossOfYrs>,
    above_id: String,
    above_content: String,
    block_id: String,
    current_text: String,
    page: crate::page_state::Page,
    session_id: String,
    open: crate::page_state::OpenPages,
) {
    let session_id_for_cleanup = session_id.clone();
    let join_pos = above_content.encode_utf16().count();
    let new_above = format!("{}{}", above_content, current_text);
    let diff = text_diff::diff_logic::get_diff(&above_content, &new_above);
    batcher_handle::push_edit(boss.clone(), above_id.clone(), diff);

    if let Err(e) = crate::db::ui_ops::delete_block(boss, block_id.clone(), session_id).await {
        leptos::logging::error!("merge: delete current failed: {:?}", e);
        show_popup(format!("merge: delete current failed: {e:?}"));
        focus::stay();
        return;
    }

    page.blocks.update(|rows| {
        rows.retain(|b| b.block_id != block_id);
        if let Some(b) = rows.iter_mut().find(|b| b.block_id == above_id) {
            b.content = new_above;
        }
    });
    let _ = open;
    crate::bbox_main_content_container::main_for_removing_emptied_group(
        page,
        session_id_for_cleanup,
    );

    focus::at_pos(above_id, join_pos);
}
