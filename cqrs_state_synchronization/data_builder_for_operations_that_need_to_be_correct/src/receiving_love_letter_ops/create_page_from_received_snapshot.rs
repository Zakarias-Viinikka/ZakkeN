use std::sync::Arc;

use error_stuff::CqrsErr;
use my_yrs_lib::doc_from_snapshot;
use my_yrs_lib::yrs_wrapper::create_bookmark;

#[derive(uniffi::Record)]
pub struct EverythingForCreatingPageFromReceivedSnapshot {
    pub page_id: String,
    pub blobbed_page: Vec<u8>,
    pub version: Vec<u8>,
    pub is_main_menu_page: bool,
}

/// Builds the new page's yrs doc from the snapshot and reads its bookmark.
pub fn create_page_from_received_snapshot(
    page_id: String,
    is_main_menu_page: bool,
    snapshot_of_edit: Vec<u8>,
    user_id: String,
    time: String,
) -> Result<EverythingForCreatingPageFromReceivedSnapshot, CqrsErr> {
    let boss = Arc::new(
        doc_from_snapshot(snapshot_of_edit.clone(), user_id, page_id.clone(), time)
            .map_err(CqrsErr::YrsErrorContainer)?,
    );
    let version = create_bookmark(boss.clone()).map_err(CqrsErr::YrsErrorContainer)?;
    Ok(EverythingForCreatingPageFromReceivedSnapshot {
        page_id,
        blobbed_page: snapshot_of_edit,
        version,
        is_main_menu_page,
    })
}