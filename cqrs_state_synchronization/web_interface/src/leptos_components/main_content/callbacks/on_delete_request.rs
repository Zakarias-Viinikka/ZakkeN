//! Backspace in an empty block, or Delete in the only block: remove the block.
//!
//! Every return path ends with exactly one caret call (see on_split.rs for why).
use leptos::prelude::*;
use leptos::task::spawn_local;

use crate::complex_state::{BlockRow, focus};
use crate::db::cached_ids::current_session_id;
use crate::leptos_components::small_components::popup::show_popup;
use crate::page_state::OpenPages;

pub fn install(open: OpenPages) -> Callback<String> {
    Callback::new(move |block_id: String| {
        let page = open.page1;
        let blocks = page.blocks.get_untracked();
        let normal_count = blocks.iter().filter(|b| !b.is_title).count();
        if normal_count <= 1 {
            // The only normal block on the page. Refused.
            focus::stay();
            return;
        }
        let above_id = block_above(&blocks, &block_id).map(|b| b.block_id.clone());
        let Some(boss) = page.boss_of_yrs.get_untracked() else {
            leptos::logging::error!("on_delete_request: no boss for block {}", block_id);
            show_popup(format!("delete failed: no open page has block {block_id}"));
            focus::stay();
            return;
        };
        let session_id = current_session_id();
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
            match above_id {
                Some(aid) => focus::at_end(aid),
                None => focus::stay(),
            }
        });
    })
}

pub(crate) fn block_above<'a>(blocks: &'a [BlockRow], block_id: &str) -> Option<&'a BlockRow> {
    let idx = blocks.iter().position(|b| b.block_id == block_id)?;
    idx.checked_sub(1).and_then(|i| blocks.get(i))
}
