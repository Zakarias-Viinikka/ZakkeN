use error_stuff::CqrsErr;

#[derive(uniffi::Record)]
pub struct EverythingForEnablingPageFromReceivedLetter {
    pub page_id: String,
}

pub fn enable_page_from_received_letter(
    page_id: String,
) -> Result<EverythingForEnablingPageFromReceivedLetter, CqrsErr> {
    Ok(EverythingForEnablingPageFromReceivedLetter { page_id })
}