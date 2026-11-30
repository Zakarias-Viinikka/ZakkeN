use yrs::{Doc, GetString, In, Map, MapRef, Text, Transact, TransactionMut, XmlTextRef};

use super::keys::{CONTENT_KEY, META_KEY};
use super::types::{EditTarget, TextEdit};
use crate::yrs_error::YrsError;

pub(crate) fn apply_edit(
    doc: &Doc,
    block: MapRef,
    edit: TextEdit,
    edit_target: EditTarget,
) -> Result<(), YrsError> {
    match edit_target {
        EditTarget::Text => edit_block_text(doc, block, edit),
        EditTarget::Meta => edit_block_meta(doc, block, edit),
    }
}

fn edit_block_text(doc: &Doc, block: MapRef, edit: TextEdit) -> Result<(), YrsError> {
    let mut txn = doc.transact_mut();
    let text_ref = block
        .get(&txn, CONTENT_KEY)
        .ok_or_else(|| crate::generic_error!("edit_block: no text field", "edit_block_text"))?
        .cast::<XmlTextRef>()
        .map_err(|_| {
            crate::generic_error!(
                "edit_block: failed to cast text field to XmlTextRef",
                "edit_block_text"
            )
        })?;

    let text_that_the_edit_applies_to = text_ref.get_string(&txn);

    helpers::apply_the_text_edit(&mut txn, &text_ref, &text_that_the_edit_applies_to, edit)
}

fn edit_block_meta(doc: &Doc, block: MapRef, edit: TextEdit) -> Result<(), YrsError> {
    let mut txn = doc.transact_mut();
    let current_meta = block
        .get(&txn, META_KEY)
        .ok_or_else(|| crate::generic_error!("edit_block: no meta field", "edit_block_meta"))?
        .cast::<String>()
        .map_err(|_| {
            crate::generic_error!(
                "edit_block: failed to cast meta field to String",
                "edit_block_meta"
            )
        })?;
    let new_meta = apply_edit_to_string(current_meta, edit)?;
    block.insert(&mut txn, META_KEY.to_string(), In::from(new_meta));
    Ok(())
}

fn apply_edit_to_string(old_meta: String, edit: TextEdit) -> Result<String, YrsError> {
    let mut chars: Vec<char> = old_meta.chars().collect();

    match edit {
        TextEdit::Insert { text, position } => {
            let pos = position as usize;
            if pos > chars.len() {
                return Err(crate::generic_error!(
                    "insert position exceeds string length",
                    "apply_edit_to_string"
                ));
            }
            chars.splice(pos..pos, text.chars());
        }
        TextEdit::Delete { text, position } => {
            let pos = position as usize;
            let delete_len = text.chars().count();
            if pos + delete_len > chars.len() {
                return Err(crate::generic_error!(
                    "delete range exceeds string length",
                    "apply_edit_to_string"
                ));
            }
            chars.drain(pos..(pos + delete_len));
        }
        TextEdit::Replace {
            old_text,
            new_text,
            position,
        } => {
            let pos = position as usize;
            let old_len = old_text.chars().count();
            if pos + old_len > chars.len() {
                return Err(crate::generic_error!(
                    "replace range exceeds string length",
                    "apply_edit_to_string"
                ));
            }
            chars.splice(pos..(pos + old_len), new_text.chars());
        }
    }

    Ok(chars.into_iter().collect())
}

mod helpers {
    use super::*;

    pub(super) fn apply_the_text_edit(
        txn: &mut TransactionMut,
        text_ref: &XmlTextRef,
        text_that_the_edit_applies_to: &str,
        edit: TextEdit,
    ) -> Result<(), YrsError> {
        match edit {
            TextEdit::Insert { text, position } => {
                let (byte_position, _) = make_the_edit_land_on_the_intended_character_even_when_the_text_has_accents_or_emoji(
                    text_that_the_edit_applies_to,
                    position,
                    0,
                    "edit_block_text",
                )?;
                text_ref.insert(txn, byte_position, &text)
            }
            TextEdit::Delete { text, position } => {
                let character_length = text.chars().count() as u32;
                let (byte_position, byte_length) = make_the_edit_land_on_the_intended_character_even_when_the_text_has_accents_or_emoji(
                    text_that_the_edit_applies_to,
                    position,
                    character_length,
                    "edit_block_text",
                )?;
                text_ref.remove_range(txn, byte_position, byte_length)
            }
            TextEdit::Replace {
                old_text,
                new_text,
                position,
            } => {
                let character_length = old_text.chars().count() as u32;
                let (byte_position, byte_length) = make_the_edit_land_on_the_intended_character_even_when_the_text_has_accents_or_emoji(
                    text_that_the_edit_applies_to,
                    position,
                    character_length,
                    "edit_block_text",
                )?;
                text_ref.remove_range(txn, byte_position, byte_length);
                text_ref.insert(txn, byte_position, &new_text)
            }
        }
        Ok(())
    }

    /// `TextEdit` counts characters, because characters are what a diff and an
    /// editor naturally count. yrs counts bytes. Without this conversion an edit
    /// to a block holding å, ä, ö or an emoji cuts at the wrong place: the letter
    /// says "the character at index 4" and the doc is told "byte 4", which sits
    /// inside the å. This turns the caller's character position and character
    /// length into the byte position and byte length that yrs actually reads.
    fn make_the_edit_land_on_the_intended_character_even_when_the_text_has_accents_or_emoji(
        text_that_the_edit_applies_to: &str,
        character_position: u32,
        character_length: u32,
        called_from: &'static str,
    ) -> Result<(u32, u32), YrsError> {
        let character_count = text_that_the_edit_applies_to.chars().count() as u64;
        let character_end = character_position as u64 + character_length as u64;

        if character_position as u64 > character_count {
            return Err(crate::generic_error!(
                format!(
                    "the edit starts at character {character_position} but the block only has {character_count} characters"
                ),
                called_from
            ));
        }
        if character_end > character_count {
            return Err(crate::generic_error!(
                format!(
                    "the edit touches characters {character_position} up to {character_end} but the block only has {character_count} characters"
                ),
                called_from
            ));
        }

        let byte_position =
            byte_offset_of_character(text_that_the_edit_applies_to, character_position as u32);
        let byte_end =
            byte_offset_of_character(text_that_the_edit_applies_to, character_end as u32);

        Ok((byte_position, byte_end - byte_position))
    }

    /// A character index past the last character means the end of the string,
    /// which is the offset wanted when the range starts or ends exactly there.
    fn byte_offset_of_character(text: &str, character_index: u32) -> u32 {
        text.char_indices()
            .nth(character_index as usize)
            .map(|(byte_offset, _)| byte_offset as u32)
            .unwrap_or(text.len() as u32)
    }
}
