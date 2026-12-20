use data_builder_for_operations_that_need_to_be_correct::{
    EverythingForEditingExistingPage, PagesUpdateCtx,
};
use error_stuff::CqrsErr;

use super::table_writes_internals::pages::update_pages_blob;
use super::transaction::run_in_transaction;

pub async fn edit_existing_page_requires_db_actions(
    ctx: EverythingForEditingExistingPage,
) -> Result<(), CqrsErr> {
    let EverythingForEditingExistingPage {
        page_id,
        new_blob,
        ..
    } = ctx;
    run_in_transaction(|| async move {
        update_pages_blob(PagesUpdateCtx {
            page_id,
            yrs_blob: new_blob,
        })
        .await?;
        Ok(())
    })
    .await
}