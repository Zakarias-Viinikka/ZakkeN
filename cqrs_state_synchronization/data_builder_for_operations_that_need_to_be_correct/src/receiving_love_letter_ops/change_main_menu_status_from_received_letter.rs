use error_stuff::CqrsErr;

#[derive(uniffi::Record)]
pub struct EverythingForChangingMainMenuStatusFromReceivedLetter {
    pub page_id: String,
    pub is_main_menu_page: bool,
}

pub fn change_main_menu_status_from_received_letter(
    page_id: String,
    is_main_menu_page: bool,
) -> Result<EverythingForChangingMainMenuStatusFromReceivedLetter, CqrsErr> {
    Ok(EverythingForChangingMainMenuStatusFromReceivedLetter {
        page_id,
        is_main_menu_page,
    })
}
