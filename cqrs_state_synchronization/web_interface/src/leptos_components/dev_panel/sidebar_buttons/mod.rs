pub mod delete_everything;
pub mod deliberate_lonewolf_button;
pub mod disabled_pages_button;
pub mod imp_or_export_button;
pub mod insert_three_pages;
pub mod recalc_all_pages_button;
pub mod reconcile_button;
pub mod reset_world;
pub mod reset_everything;
pub mod wipe_self_and_adopt_server;
pub mod wipe_server;
pub mod wipe_server_and_adopt_me;

pub use delete_everything::DeleteEverythingButton;
pub use deliberate_lonewolf_button::DeliberateLonewolfButton;
pub use disabled_pages_button::DisabledPagesButton;
pub use imp_or_export_button::ImpOrExportButton;
pub use insert_three_pages::InsertThreePagesButton;
pub use recalc_all_pages_button::RecalcAllPagesButton;
pub use reconcile_button::ReconcileButton;
pub use reset_world::ResetWorldButton;
pub use reset_everything::ResetEverythingButton;
pub use wipe_self_and_adopt_server::WipeSelfAndAdoptServerButton;
pub use wipe_server::WipeServerButton;
pub use wipe_server_and_adopt_me::WipeServerAndAdoptMeButton;

use leptos::logging::log;

pub fn reload_the_page() {
    if let Some(window) = web_sys::window() {
        if let Err(e) = window.location().reload() {
            log!("reload failed: {:?}", e);
        }
    }
}
