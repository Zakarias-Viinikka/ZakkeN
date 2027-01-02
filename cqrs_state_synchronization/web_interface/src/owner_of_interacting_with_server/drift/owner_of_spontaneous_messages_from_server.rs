use futures_channel::mpsc::{UnboundedReceiver, UnboundedSender};
use futures_util::StreamExt;
use leptos::task::spawn_local;
use server_protocol::{Response, UnsentLetter};

use super::enter_lonewolf;

/// Owns every spontaneous response the server pushes. Love letters get
/// forwarded to the task that applies them. A "your drift version
/// changed" push enters lonewolf with whatever reason the server gave.
pub fn spawn_owner_of_spontaneous_messages_from_server(
    mut rx_forward_spontaneous_server_message: UnboundedReceiver<Response>,
    tx_give_love_letter_to_receiving_task: UnboundedSender<(UnsentLetter, String)>,
) {
    spawn_local(async move {
        while let Some(response) = rx_forward_spontaneous_server_message.next().await {
            match response {
                Response::LoveLetterFromServer {
                    letter,
                    drift_version,
                } => {
                    let _ = tx_give_love_letter_to_receiving_task
                        .unbounded_send((letter, drift_version));
                }
                Response::TheDriftVersionChanged {
                    drift_version: _,
                    drift_reason,
                } => {
                    let reason = if drift_reason.is_empty() {
                        None
                    } else {
                        Some(drift_reason)
                    };
                    enter_lonewolf(reason);
                }
                Response::TheWorldWasReset {
                    drift_version: _,
                    drift_reason: _,
                } => {
                    // The server wiped the dataset and seeded it. Wipe this
                    // client the same way the dev panel's "wipe self and adopt
                    // server" button does, then reload so login registers a
                    // fresh user and bootstrap pulls the seeded pages.
                    web_log("TheWorldWasReset received; wiping local tables");
                    crate::complex_state::world_reset::plexset_world_reset_wipe_started();
                    match crate::db::dev_actions::wipe_local_and_pull_from_server().await {
                        Ok(()) => {
                            web_log("wipe done; reloading");
                            crate::leptos_components::dev_panel::sidebar_buttons::reload_the_page();
                        }
                        Err(e) => {
                            crate::leptos_components::small_components::popup::show_popup(format!(
                                "world was reset, but wiping this client failed: {e:?}"
                            ));
                        }
                    }
                }
                Response::Reply { .. } => {
                    // Replies never come down this channel.
                }
            }
        }
    });
}

fn web_log(msg: &str) {
    web_sys::console::warn_1(&wasm_bindgen::JsValue::from_str(&format!("[reset] {msg}")));
}
