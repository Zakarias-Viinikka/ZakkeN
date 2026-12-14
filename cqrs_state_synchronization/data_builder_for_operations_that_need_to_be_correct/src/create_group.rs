use error_stuff::cqrs_err::CqrsErr;
use love_letter::{LoveLetterSketch, sketch_to_bytes};
use my_yrs_lib::{
    BossOfYrs,
    yrs_wrapper::{self, PositionToInsert},
};
use std::sync::Arc;

use crate::add_block::EveryBlockInExistenceInsertCtx;
use crate::shared::{ClientLoveLetterInsertCtx, PagesUpdateCtx};

#[derive(uniffi::Record)]
pub struct EverythingForCreateGroup {
    pub pages_update: PagesUpdateCtx,
    pub group_start_insert: EveryBlockInExistenceInsertCtx,
    pub group_end_insert: EveryBlockInExistenceInsertCtx,
    pub client_love_letter: ClientLoveLetterInsertCtx,
}

/// Inserts the group_start and group_end rows in one love letter.
pub fn create_group(
    yrs: Arc<BossOfYrs>,
    group_start_block_id: String,
    group_end_block_id: String,
    group_start_position: PositionToInsert,
    group_end_position: PositionToInsert,
    group_start_meta: String,
    group_end_meta: String,
    is_part_of_main_menu_page: bool,
    session_id: String,
) -> Result<EverythingForCreateGroup, CqrsErr> {
    let bookmark_before_edit = yrs_wrapper::create_bookmark(yrs.clone())?;
    let page_id = yrs.clone().page_id();

    yrs.clone().insert_new_block_with_preexisting_id(
        group_start_block_id.clone(),
        String::new(),
        group_start_meta.clone(),
        group_start_position,
    )?;
    yrs.clone().insert_new_block_with_preexisting_id(
        group_end_block_id.clone(),
        String::new(),
        group_end_meta.clone(),
        group_end_position,
    )?;

    let snapshot_of_edit = yrs_wrapper::generate_diff_snapshot(yrs.clone(), bookmark_before_edit)?;
    let yrs_blob = yrs.clone().snapshot()?;

    let love_letter_sketch = LoveLetterSketch::CreateGroup {
        group_start_block_id: group_start_block_id.clone(),
        group_end_block_id: group_end_block_id.clone(),
        target_page_id: page_id.clone(),
    };
    let love_letter_sketch_bytes = sketch_to_bytes(&love_letter_sketch)?;

    let start_frac = yrs
        .clone()
        .get_frac_position_of_block(group_start_block_id.clone())?;
    let end_frac = yrs
        .clone()
        .get_frac_position_of_block(group_end_block_id.clone())?;

    Ok(EverythingForCreateGroup {
        pages_update: PagesUpdateCtx {
            page_id: page_id.clone(),
            yrs_blob,
        },
        group_start_insert: EveryBlockInExistenceInsertCtx {
            my_id_as_given_by_yrs: group_start_block_id,
            content: String::new(),
            id_of_page_i_belong_to: page_id.clone(),
            frac_position: start_frac,
            is_part_of_main_menu_page,
            meta: group_start_meta,
        },
        group_end_insert: EveryBlockInExistenceInsertCtx {
            my_id_as_given_by_yrs: group_end_block_id,
            content: String::new(),
            id_of_page_i_belong_to: page_id.clone(),
            frac_position: end_frac,
            is_part_of_main_menu_page,
            meta: group_end_meta,
        },
        client_love_letter: ClientLoveLetterInsertCtx {
            snapshot_of_edit,
            love_letter_sketch: love_letter_sketch_bytes,
            session_id,
            target_id: page_id,
        },
    })
}