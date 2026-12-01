use error_stuff::cqrs_err::CqrsErr;
use love_letter::{LoveLetterSketch, sketch_to_bytes};

use crate::shared::ClientLoveLetterInsertCtx;

#[derive(uniffi::Record)]
pub struct EverythingForDisablePage {
    pub page_id: String,
    pub client_love_letter: ClientLoveLetterInsertCtx,
}

/// Disabling is one column now, so there is no yrs doc to edit and nothing to
/// snapshot. The empty snapshot_of_edit is never read: the letter it belongs
/// to carries only the page_id.
pub fn disable_page(
    page_id: String,
    session_id: String,
) -> Result<EverythingForDisablePage, CqrsErr> {
    let love_letter_sketch = LoveLetterSketch::DisablePage {
        page_id: page_id.clone(),
    };
    let love_letter_sketch_bytes = sketch_to_bytes(&love_letter_sketch)?;

    let client_love_letter_ctx = ClientLoveLetterInsertCtx {
        snapshot_of_edit: Vec::new(),
        love_letter_sketch: love_letter_sketch_bytes,
        session_id,
        target_id: page_id.clone(),
    };

    Ok(EverythingForDisablePage {
        page_id,
        client_love_letter: client_love_letter_ctx,
    })
}
