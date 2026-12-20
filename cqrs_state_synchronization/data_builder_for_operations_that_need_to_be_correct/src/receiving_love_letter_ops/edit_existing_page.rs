use std::sync::Arc;

use error_stuff::CqrsErr;
use my_yrs_lib::BossOfYrs;

#[derive(uniffi::Record)]
pub struct EverythingForEditingExistingPage {
    pub page_id: String,
    pub new_blob: Vec<u8>,
    pub is_main_menu_page: bool,
}

/// Merges the snapshot into the page's yrs doc and snapshots the result.
pub fn edit_existing_page(
    page_id: String,
    snapshot_of_edit: Vec<u8>,
    is_main_menu_page: bool,
    boss: Arc<BossOfYrs>,
) -> Result<EverythingForEditingExistingPage, CqrsErr> {
    boss.clone()
        .merge_with_snapshot(snapshot_of_edit)
        .map_err(CqrsErr::YrsErrorContainer)?;
    let new_blob = boss.clone().snapshot().map_err(CqrsErr::YrsErrorContainer)?;
    Ok(EverythingForEditingExistingPage {
        page_id,
        new_blob,
        is_main_menu_page,
    })
}