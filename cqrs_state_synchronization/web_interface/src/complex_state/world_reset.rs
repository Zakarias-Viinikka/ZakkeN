//! Whether this page is wiping itself because the world was reset. Never
//! goes back to false; the reload that ends the wipe starts it fresh.
//!
//! Set by:
//! - crate::owner_of_interacting_with_server::drift::owner_of_spontaneous_messages_from_server,
//!   before it starts the wipe.
//!
//! Read by:
//! - crate::owner_of_interacting_with_server::main_for_receiving_spontaneous_love_letters_from_server,
//!   to not log in on a reconnect that the reload is about to cut off.

use std::sync::atomic::{AtomicBool, Ordering};

static WIPE_STARTED: AtomicBool = AtomicBool::new(false);

pub fn plexget_world_reset_wipe_started() -> bool {
    WIPE_STARTED.load(Ordering::SeqCst)
}

pub fn plexset_world_reset_wipe_started() {
    WIPE_STARTED.store(true, Ordering::SeqCst);
}
