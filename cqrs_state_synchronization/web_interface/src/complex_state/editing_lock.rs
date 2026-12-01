//! Whether the block editors accept input right now.
//!
//! True while an incoming love letter is being merged into the open page. The
//! merge mutates the page's yrs doc in place before the db write runs, so a
//! failure leaves the doc holding a merge that the db does not have. The
//! recovery is to throw that doc away and rebuild the open page from the db —
//! and that cannot happen while someone is typing, because the rebuild replaces
//! `page.blocks` and would drop a keystroke that is already in the UI but not
//! yet flushed.
//!
//! The db write lock does not cover this. Typing updates `page.blocks` and the
//! per-block content signals synchronously; only the flush to the db waits on
//! the write lock. So the lock says nothing about whether the UI is mid-edit.
//!
//! Only the merge path toggles it. Every editor reads it.
//!
//! Readers:
//! - `markdown_conversion/markdown_conversion.rs`, which calls `cm::set_editable`
//!   for its own editor when this changes.
//! - `page_input_executor/main_for_applying_queued_page_input_in_order.rs`
//!   (`wait_while_editing_is_locked`), which holds typed text, key presses and
//!   structural intents until the merge is done, up to
//!   EDITING_LOCK_MAX_WAIT_MS. Before the queue existed those keystrokes were
//!   silently dropped. Caret placement and reconcile do NOT wait: remote merges
//!   push their text while this is true.
//!
//! Writers: `owner_of_interacting_with_server/main_for_applying_love_letter_from_server_to_app.rs`,
//! which sets it true around the merge and false afterwards, including on the
//! error path.

use std::sync::LazyLock;

use leptos::prelude::*;

static EDITING_LOCKED: LazyLock<ArcRwSignal<bool>> = LazyLock::new(|| ArcRwSignal::new(false));

/// True while editing must not be accepted. Subscribes.
pub fn plexget_editing_locked() -> bool {
    EDITING_LOCKED.get()
}

/// True while editing must not be accepted, without subscribing.
pub fn plexget_editing_locked_untracked() -> bool {
    EDITING_LOCKED.get_untracked()
}

/// Set whether editing must not be accepted.
pub fn plexset_editing_locked(locked: bool) {
    EDITING_LOCKED.set(locked);
}
