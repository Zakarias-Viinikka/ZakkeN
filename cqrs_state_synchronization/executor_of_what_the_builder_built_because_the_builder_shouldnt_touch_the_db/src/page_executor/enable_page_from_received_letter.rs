use data_builder_for_operations_that_need_to_be_correct::EverythingForEnablingPageFromReceivedLetter;
use error_stuff::CqrsErr;

use super::table_writes_internals::every_block::mark_all_blocks_for_page_enabled;
use super::table_writes_internals::pages::update_pages_status;
use super::transaction::run_in_transaction;

pub async fn enable_page_from_received_letter_requires_db_actions(
    ctx: EverythingForEnablingPageFromReceivedLetter,
) -> Result<(), CqrsErr> {
    let EverythingForEnablingPageFromReceivedLetter { page_id } = ctx;
    run_in_transaction(|| async move {
        update_pages_status(page_id.clone(), false).await?;
        mark_all_blocks_for_page_enabled(page_id).await?;
        Ok(())
    })
    .await
}
