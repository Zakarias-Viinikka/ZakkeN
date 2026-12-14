use error_stuff::cqrs_err::CqrsErr;
use love_letter::{LoveLetterSketch, sketch_to_bytes};
use my_yrs_lib::{BossOfYrs, yrs_wrapper};
use std::sync::Arc;

use crate::shared::{ClientLoveLetterInsertCtx, PagesUpdateCtx};

#[derive(uniffi::Record)]
pub struct EverythingForMoveGroup {
    pub pages_update: PagesUpdateCtx,
    /// (block id, its new frac position), in page order.
    pub new_frac_positions: Vec<MoveGroupFrac>,
    pub client_love_letter: ClientLoveLetterInsertCtx,
}

#[derive(uniffi::Record)]
pub struct MoveGroupFrac {
    pub block_id: String,
    pub new_frac_position: String,
}

/// Moves a whole group (start, children, end, in page order) to sit after
/// `block_id_of_above` (or before `block_id_of_below`), in one love letter.
pub fn move_group(
    yrs: Arc<BossOfYrs>,
    block_ids: Vec<String>,
    block_id_of_above: Option<String>,
    block_id_of_below: Option<String>,
    session_id: String,
) -> Result<EverythingForMoveGroup, CqrsErr> {
    let bookmark_before_edit = yrs_wrapper::create_bookmark(yrs.clone())?;

    let mut above = block_id_of_above;
    for block_id in &block_ids {
        yrs.clone().move_block(
            block_id.clone(),
            above,
            block_id_of_below.clone(),
        )?;
        above = Some(block_id.clone());
    }

    let snapshot_of_edit = yrs_wrapper::generate_diff_snapshot(yrs.clone(), bookmark_before_edit)?;
    let yrs_blob = yrs.clone().snapshot()?;
    let page_id = yrs.clone().page_id();

    let mut new_frac_positions = Vec::with_capacity(block_ids.len());
    for block_id in &block_ids {
        let new_frac_position = yrs
            .clone()
            .get_frac_position_of_block(block_id.clone())?;
        new_frac_positions.push(MoveGroupFrac {
            block_id: block_id.clone(),
            new_frac_position,
        });
    }

    let love_letter_sketch = LoveLetterSketch::MoveGroup {
        block_ids,
        target_page_id: page_id.clone(),
    };
    let love_letter_sketch_bytes = sketch_to_bytes(&love_letter_sketch)?;

    Ok(EverythingForMoveGroup {
        pages_update: PagesUpdateCtx {
            page_id: page_id.clone(),
            yrs_blob,
        },
        new_frac_positions,
        client_love_letter: ClientLoveLetterInsertCtx {
            snapshot_of_edit,
            love_letter_sketch: love_letter_sketch_bytes,
            session_id,
            target_id: page_id,
        },
    })
}
