use data_builder_for_operations_that_need_to_be_correct::EverythingForChangingMainMenuStatusFromReceivedLetter;
use error_stuff::CqrsErr;

use super::table_writes_internals::every_block::mark_title_block_for_page_main_menu_status;
use super::table_writes_internals::pages::update_pages_is_main_menu_page;
use super::transaction::run_in_transaction;

pub async fn change_main_menu_status_from_received_letter_requires_db_actions(
    ctx: EverythingForChangingMainMenuStatusFromReceivedLetter,
) -> Result<(), CqrsErr> {
    let EverythingForChangingMainMenuStatusFromReceivedLetter {
        page_id,
        is_main_menu_page,
    } = ctx;
    let page_id_for_mark = page_id.clone();
    run_in_transaction(|| async move {
        update_pages_is_main_menu_page(page_id, is_main_menu_page).await?;
        mark_title_block_for_page_main_menu_status(page_id_for_mark, is_main_menu_page).await?;
        Ok(())
    })
    .await
}
