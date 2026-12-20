mod change_main_menu_status_from_received_letter;
mod create_page_from_received_snapshot;
mod disable_page_from_received_letter;
mod edit_existing_page;
mod enable_page_from_received_letter;

pub use change_main_menu_status_from_received_letter::{
    EverythingForChangingMainMenuStatusFromReceivedLetter,
    change_main_menu_status_from_received_letter,
};
pub use create_page_from_received_snapshot::{
    EverythingForCreatingPageFromReceivedSnapshot, create_page_from_received_snapshot,
};
pub use disable_page_from_received_letter::{
    EverythingForDisablingPageFromReceivedLetter, disable_page_from_received_letter,
};
pub use edit_existing_page::{EverythingForEditingExistingPage, edit_existing_page};
pub use enable_page_from_received_letter::{
    EverythingForEnablingPageFromReceivedLetter, enable_page_from_received_letter,
};