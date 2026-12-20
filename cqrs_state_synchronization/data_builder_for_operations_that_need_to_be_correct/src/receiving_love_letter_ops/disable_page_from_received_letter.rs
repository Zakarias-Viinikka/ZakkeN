use error_stuff::CqrsErr;

#[derive(uniffi::Record)]
pub struct EverythingForDisablingPageFromReceivedLetter {
    pub page_id: String,
}

pub fn disable_page_from_received_letter(
    page_id: String,
) -> Result<EverythingForDisablingPageFromReceivedLetter, CqrsErr> {
    Ok(EverythingForDisablingPageFromReceivedLetter { page_id })
}