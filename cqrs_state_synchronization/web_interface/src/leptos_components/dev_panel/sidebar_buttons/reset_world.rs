use leptos::prelude::*;
use leptos::reactive::spawn_local;
use shared_internals::ClientCommand;

use crate::{complex_state::router_handle, leptos_components::small_components::popup::show_popup};

#[component]
pub fn ResetWorldButton() -> impl IntoView {
    view! {
        <button on:click=move |_| {
            spawn_local(async move {
                if let Err(e) = router_handle::send(ClientCommand::ResetWorld).await {
                    show_popup(format!("reset world failed: {e:?}"));
                }
            });
        }>"reset world"</button>
    }
}
