use std::sync::Arc;

use error_stuff::CqrsErr;
use my_yrs_lib::BossOfYrs;

use crate::db::reads_wrapper::blocks::{ExistingBlock, get_existing_blocks_for_page};

/// One block as it sits in the page's yrs doc.
#[derive(Clone)]
pub struct BlockFromYrsDoc {
    pub block_id: String,
    pub content: String,
    pub frac_position: String,
    pub is_title: bool,
    pub meta: String,
}

pub struct CheckDiffOutcome {
    pub blocks: Vec<BlockFromYrsDoc>,
    pub differs: bool,
}

/// Compares the blocks in the page's yrs doc against the mirror rows in
/// `every_block_in_existence` and reports whether they differ.
pub async fn check_diff(
    page_id: String,
    boss: &Arc<BossOfYrs>,
) -> Result<CheckDiffOutcome, CqrsErr> {
    let blocks = read_blocks_from_yrs_doc(boss)?;
    let existing = get_existing_blocks_for_page(page_id)
        .await
        .map_err(CqrsErr::DbErrorContainer)?;
    Ok(CheckDiffOutcome {
        differs: differs(&blocks, &existing),
        blocks,
    })
}

pub fn read_blocks_from_yrs_doc(boss: &Arc<BossOfYrs>) -> Result<Vec<BlockFromYrsDoc>, CqrsErr> {
    let yrs_blocks = boss
        .clone()
        .get_entire_page()
        .map_err(CqrsErr::YrsErrorContainer)?;

    let mut blocks = Vec::with_capacity(yrs_blocks.len());
    for (idx, b) in yrs_blocks.into_iter().enumerate() {
        let frac_position = boss
            .clone()
            .get_frac_position_of_block(b.id_in_yrs.clone())
            .map_err(CqrsErr::YrsErrorContainer)?;
        blocks.push(BlockFromYrsDoc {
            block_id: b.id_in_yrs,
            content: b.text,
            frac_position,
            is_title: idx == 0,
            meta: b.metadata,
        });
    }
    Ok(blocks)
}

fn differs(blocks: &[BlockFromYrsDoc], existing: &[ExistingBlock]) -> bool {
    if blocks.len() != existing.len() {
        return true;
    }
    blocks
        .iter()
        .any(|b| match existing.iter().find(|e| e.block_id == b.block_id) {
            None => true,
            Some(e) => {
                e.content != b.content || e.meta != b.meta || e.frac_position != b.frac_position
            }
        })
}