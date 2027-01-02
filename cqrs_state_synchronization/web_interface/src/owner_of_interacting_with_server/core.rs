use std::sync::atomic::{AtomicBool, Ordering};

use drift_guard_client::connection_status::get_conn_color;
use leptos::prelude::*;
use leptos::task::spawn_local;
use shared_internals::{ConnStatus, Router};
use wasm_bindgen::prelude::*;

use crate::page_state::OpenPages;
use crate::db::cached_ids;

pub use drift_guard_client::connection_status::ConnectionStatus as ConnState;

use crate::{plexget_conn_state_untracked, plexset_conn_state};

/// True only when sync is allowed to run. Reads the status, nothing else.
pub fn sync_may_run() -> bool {
    plexget_conn_state_untracked() == ConnState::Connected
}

static LINK_STARTED: AtomicBool = AtomicBool::new(false);

/// Connect to the server. Called from the auto-connect effect in
/// `main.rs` and from the exposed `connect_to_socket` method. Idempotent:
/// subsequent calls after the first successful start do nothing.
pub fn connect_to_socket(open: OpenPages) {
    let init_done = cached_ids::INIT_DONE.get_untracked();
    let session = cached_ids::SESSION_ID.get_untracked();
    let user = cached_ids::USER_ID.get_untracked();
    if !init_done || session.is_none() || user.is_none() {
        return;
    }
    if LINK_STARTED.swap(true, Ordering::SeqCst) {
        return;
    }
    spawn_local(async move {
        connect_to_socket_on_startup(open).await;
    });
}

async fn connect_to_socket_on_startup(open: OpenPages) {
    if !super::two_tab_guard::acquire().await {
        plexset_conn_state(ConnState::TwoTabs);
        return;
    }

    install_check_if_internet_connection_is_lost_and_set_conn_state_to_offline();

    let url = build_ws_url();
    let (
        tx_give_love_letter_that_came_from_server_to_task_that_processes_it,
        rx_take_love_letter_from_server_and_process_it,
    ) = super::make_letters_channel();

    // rxtx for task_that_receives_socket_messages
    // talks to the thing that owns receiving
    // spontaneous love letters
    let (
        tx_tell_receiving_task_that_socket_reconnected_so_it_can_relogin,
        rx_hear_that_socket_reconnected_so_we_can_relogin,
    ) = futures_channel::mpsc::unbounded::<()>();

    let (tx_forward_spontaneous_server_message, rx_forward_spontaneous_server_message) =
        futures_channel::mpsc::unbounded::<server_protocol::Response>();
    super::drift::spawn_owner_of_spontaneous_messages_from_server(
        rx_forward_spontaneous_server_message,
        tx_give_love_letter_that_came_from_server_to_task_that_processes_it,
    );
    let on_conn_status_change = move |status| {
        if !matches!(status, ConnStatus::Connected) {
            crate::complex_state::unapplied_letters::plexset_unapplied_letter_targets(None);
        }
        match status {
            ConnStatus::Connecting => {
                plexset_conn_state(ConnState::Connecting(get_conn_color(
                    plexget_conn_state_untracked(),
                )))
            }
            ConnStatus::Connected => {
                plexset_conn_state(ConnState::LoggingIn);
                let _ = tx_tell_receiving_task_that_socket_reconnected_so_it_can_relogin
                    .unbounded_send(());
            }
            ConnStatus::Failed => plexset_conn_state(ConnState::Offline),
        }
    };

    let router = Router::new(
        url,
        tx_forward_spontaneous_server_message,
        on_conn_status_change,
    );

    crate::complex_state::router_handle::set(router.clone());
    // Kick the first connect attempt so we don't wait for the next
    // reconnect-task tick.
    router.attempt_reconnect();

    super::spawn_sender(router.clone());
    super::spawn_task_for_receiving_socket_messages(
        router,
        rx_take_love_letter_from_server_and_process_it,
        rx_hear_that_socket_reconnected_so_we_can_relogin,
        open,
    );
}

fn build_ws_url() -> String {
    let port = super::server_port::get_port();
    let Some(window) = web_sys::window() else {
        return format!("ws://127.0.0.1:{port}/ws");
    };
    let Ok(loc) = js_sys::Reflect::get(window.as_ref(), &JsValue::from_str("location")) else {
        return format!("ws://127.0.0.1:{port}/ws");
    };
    let protocol = js_sys::Reflect::get(&loc, &JsValue::from_str("protocol"))
        .ok()
        .and_then(|v| v.as_string())
        .unwrap_or_default();
    let hostname = js_sys::Reflect::get(&loc, &JsValue::from_str("hostname"))
        .ok()
        .and_then(|v| v.as_string())
        .unwrap_or_else(|| "127.0.0.1".to_string());
    let scheme = if protocol == "https:" { "wss" } else { "ws" };
    format!("{scheme}://{hostname}:{port}/ws")
}

fn install_check_if_internet_connection_is_lost_and_set_conn_state_to_offline() {
    let Some(window) = web_sys::window() else {
        return;
    };
    let on_offline = Closure::<dyn FnMut(web_sys::Event)>::new(move |_| {
        plexset_conn_state(ConnState::Offline);
    });
    let _ = window.add_event_listener_with_callback("offline", on_offline.as_ref().unchecked_ref());
    on_offline.forget();
}
