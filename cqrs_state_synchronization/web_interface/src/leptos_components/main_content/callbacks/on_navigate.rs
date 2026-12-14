//! Arrow up/down at a block edge: move the caret to the neighbouring block.
//!
//! Every return path ends with exactly one caret call (see on_split.rs for why).
use leptos::prelude::*;

use crate::complex_state::focus;
use crate::group_structure::{caret_eligible_row_above, caret_eligible_row_below};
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
            match caret_eligible_row_below(&blocks, idx) {
                Some(next) => focus::at_start(blocks[next].block_id.clone()),
                None => focus::stay(),
            }
        } else {
            match caret_eligible_row_above(&blocks, idx) {
                Some(prev) => focus::at_end(blocks[prev].block_id.clone()),
                None => focus::stay(),
            }
        }
    })
}
