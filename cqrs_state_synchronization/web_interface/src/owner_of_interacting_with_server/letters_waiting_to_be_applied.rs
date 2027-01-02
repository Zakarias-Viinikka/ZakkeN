use std::collections::BTreeMap;

use leptos::prelude::*;
use love_letter::{LoveLetter, deserialize_love_letter};
use server_protocol::UnsentLetter;

use crate::page_state::OpenPages;

/// Letters that have arrived but aren't applied yet, ordered by letter_id.
/// Letters for open pages come out first. A page's own letters stay in
/// order, and a letter adding a block never passes an earlier one removing
/// it (a move between pages is a remove on one and an add on the other).
#[derive(Default)]
pub struct LettersWaitingToBeApplied {
    by_id: BTreeMap<i64, Waiting>,
}

struct Waiting {
    letter: UnsentLetter,
    drift_version: String,
    page_id: String,
    adds: Vec<String>,
    removes: Vec<String>,
}

impl LettersWaitingToBeApplied {
    pub fn push(&mut self, letter: UnsentLetter, drift_version: String) {
        // A letter that doesn't decode still gets queued, so that applying
        // it reports the error.
        let (page_id, adds, removes) = deserialize_love_letter(letter.love_letter.clone())
            .map(page_and_blocks_of)
            .unwrap_or_default();
        self.by_id.insert(
            letter.letter_id,
            Waiting {
                letter,
                drift_version,
                page_id,
                adds,
                removes,
            },
        );
    }

    pub fn is_empty(&self) -> bool {
        self.by_id.is_empty()
    }

    pub fn take_next(&mut self, open: OpenPages) -> Option<(UnsentLetter, String)> {
        let left = open.page1.page_id.get_untracked();
        let right = open.page2.page_id.get_untracked();
        let mut id = self
            .by_id
            .iter()
            .find(|(_, w)| w.page_id == left || w.page_id == right)
            .or_else(|| self.by_id.iter().next())
            .map(|(id, _)| *id)?;
        while let Some(earlier) = self.must_go_before(id) {
            id = earlier;
        }
        self.by_id.remove(&id).map(|w| (w.letter, w.drift_version))
    }

    fn must_go_before(&self, id: i64) -> Option<i64> {
        let wanted = self.by_id.get(&id)?;
        self.by_id
            .range(..id)
            .find(|(_, w)| {
                w.page_id == wanted.page_id || w.removes.iter().any(|b| wanted.adds.contains(b))
            })
            .map(|(id, _)| *id)
    }
}

/// (target page, block ids added, block ids removed)
fn page_and_blocks_of(letter: LoveLetter) -> (String, Vec<String>, Vec<String>) {
    match letter {
        LoveLetter::CreateNewBlockWithId {
            target_page_id,
            block_id,
            ..
        } => (target_page_id, vec![block_id], vec![]),
        LoveLetter::CreateGroup {
            target_page_id,
            group_start_block_id,
            group_end_block_id,
            ..
        } => (
            target_page_id,
            vec![group_start_block_id, group_end_block_id],
            vec![],
        ),
        LoveLetter::RemoveBlock {
            target_page_id,
            block_id,
            ..
        } => (target_page_id, vec![], vec![block_id]),
        LoveLetter::RemoveGroup {
            target_page_id,
            group_start_block_id,
            group_end_block_id,
            ..
        } => (
            target_page_id,
            vec![],
            vec![group_start_block_id, group_end_block_id],
        ),
        LoveLetter::EditBlock { target_page_id, .. }
        | LoveLetter::CreateNewBlock { target_page_id, .. }
        | LoveLetter::MoveBlock { target_page_id, .. }
        | LoveLetter::MoveGroup { target_page_id, .. } => (target_page_id, vec![], vec![]),
        LoveLetter::CreateNewPage { page_id, .. }
        | LoveLetter::DisablePage { page_id }
        | LoveLetter::EnablePage { page_id }
        | LoveLetter::ChangeMainMenuStatus { page_id, .. } => (page_id, vec![], vec![]),
    }
}
