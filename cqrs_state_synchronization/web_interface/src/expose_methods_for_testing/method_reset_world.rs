//! Listens for `reset_world` on `window`. Sends ResetWorld to the
//! server. Same call as the "reset world" dev panel button.
//!
//! From the tester:
//!
//!     window.dispatchEvent(new CustomEvent('reset_world'))

#[macro_export]
macro_rules! method_reset_world {
    () => {
        let handle = leptos::prelude::window_event_listener_untyped("reset_world", move |_| {
            leptos::task::spawn_local(async move {
                use shared_internals::ClientCommand;
                match $crate::complex_state::router_handle::send(ClientCommand::ResetWorld).await {
                    Ok(_) => {
                        $crate::leptos_components::small_components::popup::show_popup(
                            "world reset".to_string(),
                        );
                    }
                    Err(e) => {
                        $crate::leptos_components::small_components::popup::show_popup(format!(
                            "reset world failed: {e:?}"
                        ));
                    }
                }
            });
        });
        leptos::prelude::on_cleanup(move || {
            handle.remove();
        });
    };
}
