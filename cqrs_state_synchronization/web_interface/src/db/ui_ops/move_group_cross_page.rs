use std::sync::Arc;

use data_builder_for_operations_that_need_to_be_correct::{
    add_block as build_add_block, delete_block as build_delete_block,
};
use error_stuff::CqrsErr;
use executor_of_what_the_builder_built_because_the_builder_shouldnt_touch_the_db::page_executor::{
    add_block_requires_three_db_actions, delete_block_requires_three_db_actions, run_in_transaction,
};
use my_yrs_lib::{yrs_wrapper::PositionToInsert, BossOfYrs};

use crate::complex_state::batcher_handle;
use crate::db::main_send_unsent_love_letters::main_send_unsent_love_letters;
use crate::db::reads_wrapper::pages::is_main_menu_page;
use crate::db::yrs_errors::yrs_error_at;

/// Move every block of a group (ids in page order) from one page to another:
/// delete each from the old boss and add each to the new boss under the same
/// id, all in one transaction.
pub async fn move_group_to_another_page(
    old_boss: Arc<BossOfYrs>,
    new_boss: Arc<BossOfYrs>,
    block_ids: Vec<String>,
    new_block_above_id: Option<String>,
    new_block_below_id: Option<String>,
    session_id: String,
) -> Result<(), CqrsErr> {
    batcher_handle::run_exclusive(|| async move {
        let is_main_menu_page = is_main_menu_page(new_boss.clone().page_id()).await?;

        let mut contents_and_metas: Vec<(String, String, String)> = Vec::with_capacity(block_ids.len());
        for block_id in &block_ids {
            let content = old_boss
                .clone()
                .read_block(block_id.clone())?
                .ok_or_else(|| {
                    yrs_error_at(
                        format!("no block with id: {block_id}"),
                        "move_group_to_another_page",
                        file!(),
                    )
                })?;
            let meta = old_boss
                .clone()
                .read_block_meta(block_id.clone())?
                .ok_or_else(|| {
                    yrs_error_at(
                        format!("no meta for block id: {block_id}"),
                        "move_group_to_another_page",
                        file!(),
                    )
                })?;
            contents_and_metas.push((block_id.clone(), content, meta));
        }

        let mut add_ctxs = Vec::with_capacity(block_ids.len());
        let mut above = new_block_above_id;
        for (block_id, content, meta) in contents_and_metas {
            let ctx = build_add_block(
                new_boss.clone(),
                content,
                meta,
                PositionToInsert::Between {
                    block_id_of_above: above,
                    block_id_of_below: new_block_below_id.clone(),
                },
                is_main_menu_page,
                session_id.clone(),
                Some(block_id.clone()),
            )?;
            above = Some(block_id);
            add_ctxs.push(ctx);
        }

        // Deletes are built against the old boss one after another, so each
        // letter's snapshot carries the deletes before it.
        let mut delete_ctxs = Vec::with_capacity(block_ids.len());
        for block_id in block_ids {
            delete_ctxs.push(build_delete_block(
                old_boss.clone(),
                block_id,
                session_id.clone(),
            )?);
        }

        run_in_transaction(|| async move {
            for delete_ctx in delete_ctxs {
                delete_block_requires_three_db_actions(delete_ctx).await?;
            }
            for add_ctx in add_ctxs {
                add_block_requires_three_db_actions(add_ctx).await?;
            }
            Ok(())
        })
        .await
    })
    .await?;
    main_send_unsent_love_letters();
    Ok(())
}
