//! Android-facing entry points.
//!
//! Thin wrappers around the real builder functions. The real functions
//! return `CqrsErr`, which holds `YrsError`, `DbError` or `BrokenHeart`
//! inside it. Exporting that through uniffi would mean exporting all
//! three inner types recursively. Instead these wrappers convert any
//! `CqrsErr` into `BuilderErr`, which carries a single string.
//!
//! Rust callers keep using the real functions in `create_page`,
//! `edit_block` and `disable_page`. Android calls the wrappers here.
//! Nothing about the real functions or `CqrsErr` changes.

use std::sync::Arc;

use my_yrs_lib::BossOfYrs;
use my_yrs_lib::yrs_wrapper::PositionToInsert;
use text_diff::diff_logic::DiffResult;

use crate::add_block::{EverythingForAddBlock, add_block as real_add_block};
use crate::change_main_menu_status::{
    EverythingForChangeMainMenuStatus, change_main_menu_status as real_change_main_menu_status,
};
use crate::create_group::{EverythingForCreateGroup, create_group as real_create_group};
use crate::create_page::{EverythingToInsertForNewPage, create_page as real_create_page};
use crate::delete_block::{EverythingForDeleteBlock, delete_block as real_delete_block};
use crate::disable_page::{EverythingForDisablePage, disable_page as real_disable_page};
use crate::edit_block::{EverythingForEditBlock, edit_block as real_edit_block};
use crate::edit_block_meta::{EverythingForEditBlockMeta, edit_block_meta as real_edit_block_meta};
use crate::enable_page::{EverythingForEnablePage, enable_page as real_enable_page};
use crate::move_block::{EverythingForMoveBlock, move_block as real_move_block};
use crate::move_group::{EverythingForMoveGroup, move_group as real_move_group};
use crate::remove_group::{EverythingForRemoveGroup, remove_group as real_remove_group};

/// Error type Android sees. One string, no inner types. Rust code never
/// matches on this — it's constructed at the uniffi boundary.
#[derive(Debug, thiserror::Error, uniffi::Error)]
pub enum BuilderErr {
    #[error("{0}")]
    Failed(String),
}

impl From<error_stuff::CqrsErr> for BuilderErr {
    fn from(e: error_stuff::CqrsErr) -> Self {
        BuilderErr::Failed(format!("{e:?}"))
    }
}

#[uniffi::export]
pub fn create_page(
    is_main_menu_page: bool,
    session_id: String,
) -> Result<EverythingToInsertForNewPage, BuilderErr> {
    real_create_page(is_main_menu_page, session_id).map_err(Into::into)
}

#[uniffi::export]
pub fn edit_block(
    yrs: Arc<BossOfYrs>,
    block_id: String,
    diff: DiffResult,
    session_id: String,
) -> Result<Option<EverythingForEditBlock>, BuilderErr> {
    real_edit_block(yrs, block_id, diff, session_id).map_err(Into::into)
}

#[uniffi::export]
pub fn add_block(
    yrs: Arc<BossOfYrs>,
    block_content: String,
    block_meta_data: String,
    position: PositionToInsert,
    is_part_of_main_menu_page: bool,
    session_id: String,
    insert_with_existing_block_id: Option<String>,
) -> Result<EverythingForAddBlock, BuilderErr> {
    real_add_block(
        yrs,
        block_content,
        block_meta_data,
        position,
        is_part_of_main_menu_page,
        session_id,
        insert_with_existing_block_id,
    )
    .map_err(Into::into)
}

#[uniffi::export]
pub fn delete_block(
    yrs: Arc<BossOfYrs>,
    block_id: String,
    session_id: String,
) -> Result<EverythingForDeleteBlock, BuilderErr> {
    real_delete_block(yrs, block_id, session_id).map_err(Into::into)
}

#[uniffi::export]
pub fn move_block(
    yrs: Arc<BossOfYrs>,
    block_id: String,
    block_id_of_above: Option<String>,
    block_id_of_below: Option<String>,
    session_id: String,
) -> Result<EverythingForMoveBlock, BuilderErr> {
    real_move_block(
        yrs,
        block_id,
        block_id_of_above,
        block_id_of_below,
        session_id,
    )
    .map_err(Into::into)
}

#[uniffi::export]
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
) -> Result<EverythingForCreateGroup, BuilderErr> {
    real_create_group(
        yrs,
        group_start_block_id,
        group_end_block_id,
        group_start_position,
        group_end_position,
        group_start_meta,
        group_end_meta,
        is_part_of_main_menu_page,
        session_id,
    )
    .map_err(Into::into)
}

#[uniffi::export]
pub fn edit_block_meta(
    yrs: Arc<BossOfYrs>,
    block_id: String,
    new_meta: String,
    session_id: String,
) -> Result<Option<EverythingForEditBlockMeta>, BuilderErr> {
    real_edit_block_meta(yrs, block_id, new_meta, session_id).map_err(Into::into)
}

#[uniffi::export]
pub fn remove_group(
    yrs: Arc<BossOfYrs>,
    group_start_block_id: String,
    group_end_block_id: String,
    session_id: String,
) -> Result<EverythingForRemoveGroup, BuilderErr> {
    real_remove_group(yrs, group_start_block_id, group_end_block_id, session_id)
        .map_err(Into::into)
}

#[uniffi::export]
pub fn move_group(
    yrs: Arc<BossOfYrs>,
    block_ids: Vec<String>,
    block_id_of_above: Option<String>,
    block_id_of_below: Option<String>,
    session_id: String,
) -> Result<EverythingForMoveGroup, BuilderErr> {
    real_move_group(
        yrs,
        block_ids,
        block_id_of_above,
        block_id_of_below,
        session_id,
    )
    .map_err(Into::into)
}

#[uniffi::export]
pub fn disable_page(
    page_id: String,
    session_id: String,
) -> Result<EverythingForDisablePage, BuilderErr> {
    real_disable_page(page_id, session_id).map_err(Into::into)
}

#[uniffi::export]
pub fn enable_page(
    page_id: String,
    session_id: String,
) -> Result<EverythingForEnablePage, BuilderErr> {
    real_enable_page(page_id, session_id).map_err(Into::into)
}

#[uniffi::export]
pub fn change_main_menu_status(
    page_id: String,
    is_main_menu_page: bool,
    session_id: String,
) -> Result<EverythingForChangeMainMenuStatus, BuilderErr> {
    real_change_main_menu_status(page_id, is_main_menu_page, session_id).map_err(Into::into)
}

#[uniffi::export]
pub fn change_main_menu_status_from_received_letter(
    page_id: String,
    is_main_menu_page: bool,
) -> Result<
    crate::receiving_love_letter_ops::EverythingForChangingMainMenuStatusFromReceivedLetter,
    BuilderErr,
> {
    crate::receiving_love_letter_ops::change_main_menu_status_from_received_letter(
        page_id,
        is_main_menu_page,
    )
    .map_err(Into::into)
}

#[uniffi::export]
pub fn edit_existing_page(
    page_id: String,
    snapshot_of_edit: Vec<u8>,
    is_main_menu_page: bool,
    boss: Arc<BossOfYrs>,
) -> Result<crate::receiving_love_letter_ops::EverythingForEditingExistingPage, BuilderErr> {
    crate::receiving_love_letter_ops::edit_existing_page(
        page_id,
        snapshot_of_edit,
        is_main_menu_page,
        boss,
    )
    .map_err(Into::into)
}

#[uniffi::export]
pub fn disable_page_from_received_letter(page_id: String) -> Result<crate::receiving_love_letter_ops::EverythingForDisablingPageFromReceivedLetter, BuilderErr> {
    crate::receiving_love_letter_ops::disable_page_from_received_letter(page_id).map_err(Into::into)
}

#[uniffi::export]
pub fn enable_page_from_received_letter(page_id: String) -> Result<crate::receiving_love_letter_ops::EverythingForEnablingPageFromReceivedLetter, BuilderErr> {
    crate::receiving_love_letter_ops::enable_page_from_received_letter(page_id).map_err(Into::into)
}

#[uniffi::export]
pub fn create_page_from_received_snapshot(
    page_id: String,
    is_main_menu_page: bool,
    snapshot_of_edit: Vec<u8>,
    user_id: String,
    time: String,
) -> Result<crate::receiving_love_letter_ops::EverythingForCreatingPageFromReceivedSnapshot, BuilderErr> {
    crate::receiving_love_letter_ops::create_page_from_received_snapshot(
        page_id,
        is_main_menu_page,
        snapshot_of_edit,
        user_id,
        time,
    )
    .map_err(Into::into)
}
