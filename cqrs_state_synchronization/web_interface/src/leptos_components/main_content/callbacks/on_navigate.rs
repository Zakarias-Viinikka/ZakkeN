//! Arrow up/down at a block edge: move the caret to the neighbouring block.
//!
//! Every return path ends with exactly one caret call (see on_split.rs for why).
use leptos::prelude::*;

use crate::complex_state::focus;
use crate::page_state::OpenPages;

pub fn install(open: OpenPages) -> Callback<(String, bool)> {
    Callback::new(move |(block_id, go_down): (String, bool)| {
        let blocks = open
            .get_blocks_for_page_with_specific_block(&block_id)
            .unwrap_or_default();
        let Some(idx) = blocks.iter().position(|b| b.block_id == block_id) else {
            leptos::logging::error!("on_navigate: block {} is not on any open page", block_id);
            focus::stay();
            return;
        };
        if go_down {
            match blocks.get(idx + 1) {
                Some(next) => focus::at_start(next.block_id.clone()),
                None => focus::stay(),
            }
        } else if idx > 0 {
            focus::at_end(blocks[idx - 1].block_id.clone());
        } else {
            focus::stay();
        }
    })
}
