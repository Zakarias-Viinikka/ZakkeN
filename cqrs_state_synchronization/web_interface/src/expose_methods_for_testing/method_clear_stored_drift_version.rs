//! Listens for `clear_stored_drift_version` on `window`. Deletes the
//! stored drift_version from key_value_storage and does not reload. On
//! the next reload the client logs in with no stored drift version.
//!
//! From the tester:
//!
//!     window.dispatchEvent(new CustomEvent('clear_stored_drift_version'))

#[macro_export]
macro_rules! method_clear_stored_drift_version {
    () => {
        let handle = leptos::prelude::window_event_listener_untyped(
            "clear_stored_drift_version",
            move |_| {
                leptos::task::spawn_local(async move {
                    match $crate::db::key_value_storage_db_actions::delete_client_drift_version()
                        .await
                    {
                        Ok(()) => {}
                        Err(e) => {
                            $crate::leptos_components::small_components::popup::show_popup(
                                format!("clear_stored_drift_version: {e:?}"),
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
