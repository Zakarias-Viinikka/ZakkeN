use error_stuff::cqrs_err::CqrsErr;
use love_letter::{LoveLetterSketch, sketch_to_bytes};
use my_yrs_lib::{BossOfYrs, yrs_wrapper};
use std::sync::Arc;

use crate::shared::{ClientLoveLetterInsertCtx, PagesUpdateCtx};

#[derive(uniffi::Record)]
pub struct EverythingForRemoveGroup {
    pub pages_update: PagesUpdateCtx,
    pub group_start_block_id: String,
    pub group_end_block_id: String,
    pub client_love_letter: ClientLoveLetterInsertCtx,
}

/// Removes the group_start and group_end rows in one love letter. Children are
/// untouched and stay as ordinary blocks.
pub fn remove_group(
    yrs: Arc<BossOfYrs>,
    group_start_block_id: String,
    group_end_block_id: String,
    session_id: String,
) -> Result<EverythingForRemoveGroup, CqrsErr> {
    let bookmark_before_edit = yrs_wrapper::create_bookmark(yrs.clone())?;

    yrs.clone().delete_block(group_start_block_id.clone())?;
    yrs.clone().delete_block(group_end_block_id.clone())?;

    let snapshot_of_edit = yrs_wrapper::generate_diff_snapshot(yrs.clone(), bookmark_before_edit)?;
    let yrs_blob = yrs.clone().snapshot()?;
    let page_id = yrs.clone().page_id();

    let love_letter_sketch = LoveLetterSketch::RemoveGroup {
        group_start_block_id: group_start_block_id.clone(),
        group_end_block_id: group_end_block_id.clone(),
        target_page_id: page_id.clone(),
    };
    let love_letter_sketch_bytes = sketch_to_bytes(&love_letter_sketch)?;

    Ok(EverythingForRemoveGroup {
        pages_update: PagesUpdateCtx {
            page_id: page_id.clone(),
            yrs_blob,
        },
        group_start_block_id,
        group_end_block_id,
        client_love_letter: ClientLoveLetterInsertCtx {
            snapshot_of_edit,
            love_letter_sketch: love_letter_sketch_bytes,
            session_id,
            target_id: page_id,
        },
    })
}
