use std::sync::Arc;

use data_builder_for_operations_that_need_to_be_correct::{
    add_block as build_add_block, delete_block as build_delete_block,
    move_block as build_move_block,
};
use error_stuff::CqrsErr;
use executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db::page_executor::{
    add_block_requires_three_db_actions, delete_block_requires_three_db_actions,
    move_block_requires_three_db_actions, run_in_transaction,
};
use my_yrs_lib::{BossOfYrs, yrs_wrapper::PositionToInsert};

use crate::complex_state::batcher_handle;
use crate::db::main_send_unsent_love_letters::main_send_unsent_love_letters;
use crate::db::reads_wrapper::pages::is_main_menu_page;
use crate::db::yrs_errors::yrs_error_at;

/// Move a block within its own page.
///
/// Takes the open page's boss, the way `add_block` and `delete_block` do.
/// Loading a fresh boss from the db (the old shape) moved the block in a copy
/// the open page's doc never saw: the db briefly held the new frac, then the
/// open page's next flush wrote a blob without the move while the mirror kept
/// the new frac, and a later remote letter made reconcile emit `UpdateFrac`
/// and undo the drag for good.
pub async fn move_block(
    yrs: Arc<BossOfYrs>,
    block_id: String,
    block_id_of_above: Option<String>,
    block_id_of_below: Option<String>,
    session_id: String,
) -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        let ctx = build_move_block(
            yrs,
            block_id,
            block_id_of_above,
            block_id_of_below,
            session_id,
        )?;
        move_block_requires_three_db_actions(ctx).await?;
        Ok(())
    })
    .await?;
    main_send_unsent_love_letters();
    Ok(())
}

pub async fn move_block_to_another_page(
    old_boss: Arc<BossOfYrs>,
    new_boss: Arc<BossOfYrs>,
    block_id: String,
    new_block_above_id: Option<String>,
    new_block_below_id: Option<String>,
    session_id: String,
) -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        let content = old_boss
            .clone()
            .read_block(block_id.clone())?
            .ok_or_else(|| {
                yrs_error_at(
                    format!("no block with id: {block_id}"),
                    "move_block_to_another_page",
                    file!(),
                )
            })?;
        let meta = old_boss
            .clone()
            .read_block_meta(block_id.clone())?
            .ok_or_else(|| {
                yrs_error_at(
                    format!("no meta for block id: {block_id}"),
                    "move_block_to_another_page",
                    file!(),
                )
            })?;
        let is_main_menu_page = is_main_menu_page(new_boss.clone().page_id()).await?;
        let delete_ctx = build_delete_block(old_boss, block_id.clone(), session_id.clone())?;
        let add_ctx = build_add_block(
            new_boss,
            content,
            meta,
            PositionToInsert::Between {
                block_id_of_above: new_block_above_id,
                block_id_of_below: new_block_below_id,
            },
            is_main_menu_page,
            session_id,
            Some(block_id),
        )?;
        run_in_transaction(|| async move {
            delete_block_requires_three_db_actions(delete_ctx).await?;
            add_block_requires_three_db_actions(add_ctx).await?;
            Ok(())
        })
        .await
    })
    .await?;
    main_send_unsent_love_letters();
    Ok(())
}
