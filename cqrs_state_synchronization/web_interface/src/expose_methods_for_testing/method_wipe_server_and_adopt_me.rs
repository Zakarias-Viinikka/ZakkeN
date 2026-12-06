//! Listens for `wipe_server_and_adopt_me` on `window`. Same action as the
//! dev panel button, minus the popup and the reload: when this resolves
//! the client's dataset is on the server, and the tester reloads itself
//! when it wants the bootstrap pull to start. The reload is what
//! reconnects and asks for the pages back.
//!
//! From the tester:
//!
//!     window.dispatchEvent(new CustomEvent('wipe_server_and_adopt_me'))

#[macro_export]
macro_rules! method_wipe_server_and_adopt_me {
    () => {
        let handle = leptos::prelude::window_event_listener_untyped(
            "wipe_server_and_adopt_me",
            move |_| {
                leptos::task::spawn_local(async move {
                    match $crate::db::dev_actions::wipe_server_and_adopt_me().await {
                        Ok(()) => {
                            $crate::leptos_components::small_components::popup::show_popup(
                                "server wiped and adopted this client".to_string(),
                            );
                        }
                        Err(e) => {
                            $crate::leptos_components::small_components::popup::show_popup(
                                format!("wipe server and adopt me failed: {e}"),
                            );
                        }
                    }
                });
            },
        );
        leptos::prelude::on_cleanup(move || {
            handle.remove();
        });
    };
}
