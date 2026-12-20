use error_stuff::cqrs_err::CqrsErr;
use love_letter::{LoveLetterSketch, sketch_to_bytes};

use crate::shared::ClientLoveLetterInsertCtx;

#[derive(uniffi::Record)]
pub struct EverythingForChangeMainMenuStatus {
    pub page_id: String,
    pub is_main_menu_page: bool,
    pub client_love_letter: ClientLoveLetterInsertCtx,
}

/// The menu flag is not in the yrs doc, so there is no snapshot to take. The
/// empty snapshot_of_edit is never read: the letter carries only the page_id
/// and the flag.
pub fn change_main_menu_status(
    page_id: String,
    is_main_menu_page: bool,
    session_id: String,
) -> Result<EverythingForChangeMainMenuStatus, CqrsErr> {
    let love_letter_sketch = LoveLetterSketch::ChangeMainMenuStatus {
        page_id: page_id.clone(),
        is_main_menu_page,
    };
    let love_letter_sketch_bytes = sketch_to_bytes(&love_letter_sketch)?;

    let client_love_letter_ctx = ClientLoveLetterInsertCtx {
        snapshot_of_edit: Vec::new(),
        love_letter_sketch: love_letter_sketch_bytes,
        session_id,
        target_id: page_id.clone(),
    };

    Ok(EverythingForChangeMainMenuStatus {
        page_id,
        is_main_menu_page,
        client_love_letter: client_love_letter_ctx,
    })
}
