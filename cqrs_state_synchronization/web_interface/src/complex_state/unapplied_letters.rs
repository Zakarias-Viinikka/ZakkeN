//! The love letters we know are unapplied: letter_id to target page.
//! None means the server hasn't told us on this connection.
//!
//! Set by:
//! - crate::owner_of_interacting_with_server::main_for_asking_how_many_changes_are_unapplied,
//!   replaced on every answer from the server.
//! - crate::owner_of_interacting_with_server::main_for_receiving_spontaneous_love_letters_from_server,
//!   one letter removed when the server confirms its ack.
//! - crate::owner_of_interacting_with_server::core, cleared when the socket
//!   is connecting or failed.
//!
//! Read by:
//! - crate::leptos_components::main_content::background_activity_indicator.
//! - crate::owner_of_interacting_with_server::main_for_asking_how_many_changes_are_unapplied,
//!   to tell whether an arriving letter is news.

use std::collections::HashMap;
use std::sync::LazyLock;

use leptos::prelude::*;

static TARGET_PAGES: LazyLock<ArcRwSignal<Option<HashMap<i64, String>>>> =
    LazyLock::new(|| ArcRwSignal::new(None));

pub fn plexget_unapplied_letter_targets() -> Option<HashMap<i64, String>> {
    TARGET_PAGES.get()
}

pub fn plexget_letter_is_known_untracked(letter_id: i64) -> bool {
    TARGET_PAGES
        .with_untracked(|letters| letters.as_ref().is_some_and(|l| l.contains_key(&letter_id)))
}

pub fn plexset_unapplied_letter_targets(letters: Option<HashMap<i64, String>>) {
    TARGET_PAGES.set(letters);
}

pub fn plexset_letter_as_applied(letter_id: i64) {
    TARGET_PAGES.update(|letters| {
        if let Some(letters) = letters {
            letters.remove(&letter_id);
        }
    });
}