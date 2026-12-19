//! Listens for `set_port` on `window`. When fired, the event's `detail`
//! (a number) becomes the server port: the connect code uses it right away
//! and it is saved to key_value_storage so it survives reloads.
//!
//! The tester fires this while the app is still on `/setup`. Nothing
//! connects until `USER_ID` exists, so the port is in place by then.
//!
//! From the tester:
//!
//!     window.dispatchEvent(new CustomEvent('set_port', { detail: 41495 }))

#[macro_export]
macro_rules! method_set_port {
    () => {
        let handle = leptos::prelude::window_event_listener_untyped("set_port", move |ev| {
            if let Ok(custom_ev) = wasm_bindgen::JsCast::dyn_into::<web_sys::CustomEvent>(ev) {
                let detail = custom_ev.detail();
                if let Some(n) = detail.as_f64() {
                    leptos::task::spawn_local(async move {
                        if let Err(e) =
                            $crate::owner_of_interacting_with_server::server_port::set_port(
                                n as u16,
                            )
                            .await
                        {
                            $crate::leptos_components::small_components::popup::show_popup(
                                format!("set_port: {e:?}"),
                            );
                        }
                    });
                }
            }
        });
        leptos::prelude::on_cleanup(move || {
            handle.remove();
        });
    };
}