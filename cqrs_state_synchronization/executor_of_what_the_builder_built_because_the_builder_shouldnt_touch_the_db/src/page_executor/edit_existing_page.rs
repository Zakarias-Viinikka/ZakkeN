use std::future::Future;

use data_builder_for_operations_that_need_to_be_correct::{
    EverythingForEditingExistingPage, PagesUpdateCtx,
};
use error_stuff::CqrsErr;

use super::table_writes_internals::pages::update_pages_blob;
use super::transaction::run_in_transaction;

/// `update_every_block_in_existence` runs in the same transaction as the `pages` write.
pub async fn edit_existing_page_requires_db_actions(
    ctx: EverythingForEditingExistingPage,
    update_every_block_in_existence: impl Future<Output = Result<(), CqrsErr>>,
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
        update_every_block_in_existence.await
    })
    .await
}