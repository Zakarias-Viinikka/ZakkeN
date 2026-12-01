//! Listens for `reset_to_version_0` on `window`. Wipes everything, rebuilds
//! the version0 schema, seeds three pages in the old blob shape (two active,
//! one disabled), then reloads. The reload is what runs the migration chain,
//! so the chain is exercised the same way a real old db would exercise it.
//!
//! From the tester:
//!
//!     window.dispatchEvent(new CustomEvent('reset_to_version_0'))

#[macro_export]
macro_rules! method_reset_to_version_0 {
    () => {
        let handle =
            leptos::prelude::window_event_listener_untyped("reset_to_version_0", move |_| {
                leptos::task::spawn_local(async move {
                    match $crate::db::test_ops_for_db::reset_to_version_0().await {
                        Ok(()) => {
                            $crate::leptos_components::dev_panel::sidebar_buttons::reload_the_page(
                            );
                        }
                        Err(e) => {
                            $crate::leptos_components::small_components::popup::show_popup(
                                format!("reset_to_version_0: {e:?}"),
                            );
                        }
                    }
                });
            });
        leptos::prelude::on_cleanup(move || {
            handle.remove();
        });
    };
}
