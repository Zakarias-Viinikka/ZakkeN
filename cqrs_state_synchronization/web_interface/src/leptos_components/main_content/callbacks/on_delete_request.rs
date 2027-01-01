//! Backspace in an empty block, or Delete in the only block: remove the block.
//!
//! Every return path ends with exactly one caret call (see on_split.rs for why).
use leptos::prelude::*;
use leptos::task::spawn_local;

use crate::complex_state::focus;
use crate::db::cached_ids::current_session_id;
use crate::group_structure::{RowKind, caret_eligible_row_above, kind_of};
use crate::leptos_components::small_components::popup::show_popup;
use crate::page_state::OpenPages;

pub fn install(open: OpenPages) -> Callback<String> {
    Callback::new(move |block_id: String| {
        let Some(page) = open.page_for_block(&block_id) else {
            focus::stay();
            return;
        };
        let blocks = page.blocks.get_untracked();
        let Some(idx) = blocks.iter().position(|b| b.block_id == block_id) else {
            focus::stay();
            return;
        };
        if !matches!(kind_of(&blocks[idx]), RowKind::Text) {
            // A group marker row is not a normal block. Deleting it here would
            // tear the group apart; groups are removed through their own action.
            focus::stay();
            return;
        }
        let normal_count = blocks
            .iter()
            .filter(|b| !b.is_title && matches!(kind_of(b), RowKind::Text))
            .count();
        if normal_count <= 1 {
            // The only normal block on the page. Refused.
            focus::stay();
            return;
        }
        let above_id = caret_eligible_row_above(&blocks, idx).map(|i| blocks[i].block_id.clone());
        let Some(boss) = page.boss_of_yrs.get_untracked() else {
            leptos::logging::error!("on_delete_request: no boss for block {}", block_id);
            show_popup(format!("delete failed: no open page has block {block_id}"));
            focus::stay();
            return;
        };
        let session_id = current_session_id();
        let session_id_for_cleanup = session_id.clone();
        let page_for_cleanup = page;
        spawn_local(async move {
            if let Err(e) =
                crate::db::ui_ops::delete_block(boss, block_id.clone(), session_id).await
            {
                leptos::logging::error!("delete block failed: {:?}", e);
                show_popup(format!("delete block failed: {e:?}"));
                focus::stay();
                return;
            }
            page.blocks.update(|rows| {
                rows.retain(|b| b.block_id != block_id);
            });
            crate::bbox_main_content_container::main_for_removing_emptied_group(
                page_for_cleanup,
                session_id_for_cleanup,
            );
            match above_id {
                Some(aid) => focus::at_end(aid),
                None => focus::stay(),
            }
        });
    })
}
