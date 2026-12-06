use leptos::prelude::*;
use leptos::reactive::spawn_local;

use crate::{
    db::dev_actions::wipe_server_and_adopt_me,
    leptos_components::{
        dev_panel::sidebar_buttons::reload_the_page, small_components::popup::show_popup,
    },
};

/// How long the popup stays up before the page reloads. The reload is
/// what makes the client pull the adopted dataset down, so it can't be
/// skipped; this only delays it long enough to read the popup.
const RELOAD_DELAY_MS: u32 = 2000;

#[component]
pub fn WipeServerAndAdoptMeButton() -> impl IntoView {
    view! {
        <button on:click=move |_| {
            spawn_local(async move {
                match wipe_server_and_adopt_me().await {
                    Ok(()) => {
                        show_popup("Server wiped and adopted this client".to_string());
                        gloo_timers::future::TimeoutFuture::new(RELOAD_DELAY_MS).await;
                        reload_the_page();
                    }
                    Err(e) => show_popup(format!("wipe server and adopt me: {e}")),
                }
            });
        }>"wipe server and adopt me"</button>
    }
}