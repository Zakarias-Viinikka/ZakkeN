//! Caller pov: ask the server for one batch of pages from an import zip.
//! The caller owns the cursor: pass `None` the first time, then the last
//! page_id it received, until `has_more` is false.

use server_protocol::{
    ImportPagesPayload, ImportPagesReply, ListExportZipsReply, ServErr,
};
use shared_internals::ClientCommand;

use super::reconcile_requests::decode_reply;
use crate::complex_state::router_handle;

pub async fn fetch_import_pages(
    zip_path: String,
    after_page_id: Option<String>,
    limit: usize,
) -> Result<ImportPagesReply, ServErr> {
    let bytes = router_handle::send(ClientCommand::ImportPages(ImportPagesPayload {
        zip_path,
        after_page_id,
        limit,
    }))
    .await?;
    decode_reply::<ImportPagesReply>(&bytes)
}

/// Ask the server which export zips sit in its downloads folder. The
/// browser can't look there itself, so the server hands back both the
/// file names to show and the paths to send back when importing.
pub async fn fetch_export_zips() -> Result<ListExportZipsReply, ServErr> {
    let bytes = router_handle::send(ClientCommand::ListExportZips).await?;
    decode_reply::<ListExportZipsReply>(&bytes)
}
