use std::sync::Arc;

use data_builder_for_operations_that_need_to_be_correct::{
    create_group as build_create_group, edit_block_meta as build_edit_block_meta,
    remove_group as build_remove_group,
};
use error_stuff::CqrsErr;
use executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db::page_executor::{
    create_group_requires_three_db_actions, edit_block_meta_requires_three_db_actions,
    remove_group_requires_three_db_actions,
};
use my_yrs_lib::yrs_wrapper::PositionToInsert;
use my_yrs_lib::BossOfYrs;

use crate::complex_state::batcher_handle;
use crate::db::main_send_unsent_love_letters::main_send_unsent_love_letters;
use crate::db::reads_wrapper::pages::is_main_menu_page;

pub async fn create_group(
    boss: Arc<BossOfYrs>,
    group_start_block_id: String,
    group_end_block_id: String,
    group_start_position: PositionToInsert,
    group_end_position: PositionToInsert,
    group_start_meta: String,
    group_end_meta: String,
    session_id: String,
) -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        let is_main_menu_page = is_main_menu_page(boss.clone().page_id()).await?;
        let ctx = build_create_group(
            boss,
            group_start_block_id,
            group_end_block_id,
            group_start_position,
            group_end_position,
            group_start_meta,
            group_end_meta,
            is_main_menu_page,
            session_id,
        )?;
        create_group_requires_three_db_actions(ctx).await?;
        Ok(())
    })
    .await?;
    main_send_unsent_love_letters();
    Ok(())
}

/// Move a whole group (its rows in page order) to sit after `block_id_of_above`
/// / before `block_id_of_below`, on the same page.
pub async fn move_group(
    boss: Arc<BossOfYrs>,
    block_ids: Vec<String>,
    block_id_of_above: Option<String>,
    block_id_of_below: Option<String>,
    session_id: String,
) -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        let ctx = data_builder_for_operations_that_need_to_be_correct::move_group(
            boss,
            block_ids,
            block_id_of_above,
            block_id_of_below,
            session_id,
        )?;
        executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db::page_executor::move_group_requires_three_db_actions(
            ctx,
        )
        .await?;
        Ok(())
    })
    .await?;
    main_send_unsent_love_letters();
    Ok(())
}

pub async fn remove_group(
    boss: Arc<BossOfYrs>,
    group_start_block_id: String,
    group_end_block_id: String,
    session_id: String,
) -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        let ctx = build_remove_group(
            boss,
            group_start_block_id,
            group_end_block_id,
            session_id,
        )?;
        remove_group_requires_three_db_actions(ctx).await?;
        Ok(())
    })
    .await?;
    main_send_unsent_love_letters();
    Ok(())
}

/// Replaces the group_start's whole meta string (e.g. flipping hide_group).
pub async fn set_block_meta(
    boss: Arc<BossOfYrs>,
    block_id: String,
    new_meta: String,
    session_id: String,
) -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        let Some(ctx) = build_edit_block_meta(boss, block_id, new_meta, session_id)? else {
            return Ok(());
        };
        edit_block_meta_requires_three_db_actions(ctx).await?;
        Ok(())
    })
    .await?;
    main_send_unsent_love_letters();
    Ok(())
}
