use error_stuff::cqrs_err::CqrsErr;
use love_letter::{LoveLetterSketch, sketch_to_bytes};
use my_yrs_lib::{BossOfYrs, EditTarget, TextEdit, yrs_wrapper};
use std::sync::Arc;

use crate::shared::{ClientLoveLetterInsertCtx, PagesUpdateCtx};

#[derive(uniffi::Record)]
pub struct EverythingForEditBlockMeta {
    pub pages_update: PagesUpdateCtx,
    pub block_id: String,
    pub new_meta: String,
    pub client_love_letter: ClientLoveLetterInsertCtx,
}

/// Replaces a block's whole metadata string. `None` when the meta already
/// equals `new_meta`. Meta is a plain string value in the yrs map, so this is
/// last-writer-wins, not a character-level merge.
pub fn edit_block_meta(
    yrs: Arc<BossOfYrs>,
    block_id: String,
    new_meta: String,
    session_id: String,
) -> Result<Option<EverythingForEditBlockMeta>, CqrsErr> {
    let old_meta = yrs.clone().read_block_meta(block_id.clone())?.ok_or_else(|| {
        error_stuff::cqrs_err::CqrsErr::YrsErrorContainer(my_yrs_lib::YrsError::GenericError {
            info: my_yrs_lib::yrs_error::ErrorInfo {
                error_msg: format!("no meta for block id: {block_id}"),
                file: file!().to_string(),
                method: "edit_block_meta".to_string(),
            },
        })
    })?;
    if old_meta == new_meta {
        return Ok(None);
    }

    let bookmark_before_edit = yrs_wrapper::create_bookmark(yrs.clone())?;

    let text_edit = TextEdit::Replace {
        old_text: old_meta,
        new_text: new_meta.clone(),
        position: 0,
    };
    yrs.clone()
        .edit_text_block(block_id.clone(), text_edit.clone(), EditTarget::Meta)?;

    let snapshot_of_edit = yrs_wrapper::generate_diff_snapshot(yrs.clone(), bookmark_before_edit)?;
    let yrs_blob = yrs.clone().snapshot()?;
    let page_id = yrs.clone().page_id();

    let love_letter_sketch = LoveLetterSketch::EditBlock {
        text_edit,
        edit_target: EditTarget::Meta,
        target_page_id: page_id.clone(),
        block_id: block_id.clone(),
    };
    let love_letter_sketch_bytes = sketch_to_bytes(&love_letter_sketch)?;

    Ok(Some(EverythingForEditBlockMeta {
        pages_update: PagesUpdateCtx {
            page_id: page_id.clone(),
            yrs_blob,
        },
        block_id,
        new_meta,
        client_love_letter: ClientLoveLetterInsertCtx {
            snapshot_of_edit,
            love_letter_sketch: love_letter_sketch_bytes,
            session_id,
            target_id: page_id,
        },
    }))
}
