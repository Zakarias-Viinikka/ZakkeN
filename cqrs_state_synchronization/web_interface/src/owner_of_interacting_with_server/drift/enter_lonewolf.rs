use leptos::task::spawn_local;

use crate::db::key_value_storage_db_actions;
use crate::leptos_components::small_components::popup::show_popup;

use super::super::ConnState;
use crate::{plexget_conn_state_untracked, plexset_conn_state};

/// Sync is stopped because the client's drift version and the server's
/// don't match. Flips the status immediately (gating takes effect at
/// once), then reads the popup-once flag in the background and shows
/// the reason (or a generic message) only if it's still true.
/// The state to move to when a client deliberately enters lonewolf.
///
/// `Connected`, `LoggingIn` and `Lonewolf` all mean "we have a socket
/// or we're about to"; the socket keeps running, only sync pauses, so
/// the next state is plain `Lonewolf`. Everything else means the socket
/// isn't up, so it's `LonewolfAndOffline`.
///
/// `Lonewolf` must be in the first arm: entering lonewolf twice has to
/// be a no-op, not a downgrade to `LonewolfAndOffline`. This function
/// is the only place that decision lives — the dev-panel and test-event
/// paths call it too, so all three agree.
pub fn state_after_entering_lonewolf(current: ConnState) -> ConnState {
    match current {
        ConnState::Connected | ConnState::Lonewolf | ConnState::LoggingIn => ConnState::Lonewolf,
        _ => ConnState::LonewolfAndOffline,
    }
}

pub fn enter_lonewolf(reason: Option<String>) {
    let next = state_after_entering_lonewolf(plexget_conn_state_untracked());
    plexset_conn_state(next);
    spawn_local(async move {
        let should = key_value_storage_db_actions::get_should_i_drift_popup()
            .await
            .unwrap_or(true);
        if !should {
            return;
        }
        let message = match reason {
            Some(r) => format!("out of sync with server: {r}"),
            None => "out of sync with server".to_string(),
        };
        show_popup(message);
        if let Err(e) = key_value_storage_db_actions::set_should_i_drift_popup(false).await {
            leptos::logging::warn!("set_should_i_drift_popup(false): {e:?}");
        }
    });
}
