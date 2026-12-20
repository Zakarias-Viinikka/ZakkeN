use data_builder_for_operations_that_need_to_be_correct::{
    EverythingForCreatingPageFromReceivedSnapshot, PagesInsertCtx,
};
use error_stuff::CqrsErr;

use super::table_writes_internals::pages::insert_into_pages;
use super::transaction::run_in_transaction;

pub async fn create_page_from_received_snapshot_requires_db_actions(
    ctx: EverythingForCreatingPageFromReceivedSnapshot,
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
        Ok(())
    })
    .await
}