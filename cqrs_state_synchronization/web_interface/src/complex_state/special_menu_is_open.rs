//! Whether the special menu (ctrl + e) is open.
//!
//! Anyone who wants the menu gone calls `close_special_menu()`. No menu
//! internals, no callbacks passed down just to flip a flag.
//!
//! Who touches it (paths from the crate root):
//!
//! - `bbox_drag_reorder_container/drag_reorder_container.rs`
//!   - reads it with `plexget_special_menu_is_open` to decide whether
//!     `SpecialMenu` is rendered at all.
//!   - opens it with `plexset_special_menu_is_open(true)` when the user presses
//!     ctrl + e with the menu closed. Without this the menu cannot be opened.
//!   - closes it when ctrl + e is pressed with the menu open, and puts the
//!     caret back where it was.
//!   - closes it when an action in the menu is done: placing a marker, Clear,
//!     Copy, Cut, Delete, Group, delete group, linking to an existing page,
//!     creating a new page. Without this the menu would stay on top of the page
//!     after the action.
//!   - closes it when the container is disposed. The flag is global, so
//!     without this a menu left open would be open again on the next mount.
//!
//! `leptos_components/special_menu/` does not touch it. Its components run the
//! callbacks the container hands them. A component there that needs to close
//! the menu itself can call `close_special_menu()`.
//!
//! From a caller pov: `close_special_menu()` and nothing else to know.
use std::sync::LazyLock;

use leptos::prelude::*;

static SPECIAL_MENU_IS_OPEN: LazyLock<ArcRwSignal<bool>> =
    LazyLock::new(|| ArcRwSignal::new(false));

/// For view closures: reading here makes the closure re-run when the flag changes.
pub fn plexget_special_menu_is_open() -> bool {
    SPECIAL_MENU_IS_OPEN.get()
}

/// For event handlers, where nothing is tracking.
pub fn plexget_special_menu_is_open_untracked() -> bool {
    SPECIAL_MENU_IS_OPEN.get_untracked()
}

pub fn plexset_special_menu_is_open(b: bool) {
    SPECIAL_MENU_IS_OPEN.set(b);
}

pub fn close_special_menu() {
    plexset_special_menu_is_open(false);
}
