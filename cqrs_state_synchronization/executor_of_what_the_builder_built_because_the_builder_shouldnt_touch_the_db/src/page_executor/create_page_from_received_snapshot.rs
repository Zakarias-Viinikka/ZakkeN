use data_builder_for_operations_that_need_to_be_correct::{
    EveryBlockInExistenceInsertCtx, EverythingForCreatingPageFromReceivedSnapshot, PagesInsertCtx,
};
use error_stuff::CqrsErr;

use super::table_writes_internals::every_block::insert_block_row;
use super::table_writes_internals::pages::insert_into_pages;
use super::transaction::run_in_transaction;

/// `blocks` is every block of the new page, in page order. The first is the title.
pub async fn create_page_from_received_snapshot_requires_db_actions(
    ctx: EverythingForCreatingPageFromReceivedSnapshot,
    blocks: Vec<EveryBlockInExistenceInsertCtx>,
) -> Result<(), CqrsErr> {
    let EverythingForCreatingPageFromReceivedSnapshot {
        page_id,
        blobbed_page,
        version,
        is_main_menu_page,
    } = ctx;
    run_in_transaction(|| async move {
        insert_into_pages(PagesInsertCtx {
            page_id,
            blobbed_page,
            version,
            is_main_menu_page,
        })
        .await?;
        for (index, block) in blocks.into_iter().enumerate() {
            insert_block_row(
                index == 0,
                block.my_id_as_given_by_yrs,
                block.content,
                block.id_of_page_i_belong_to,
                block.frac_position,
                block.is_part_of_main_menu_page,
                block.meta,
            )
            .await?;
        }
        Ok(())
    })
    .await
}