use leptos::logging::log;
use leptos::prelude::*;
use leptos::task::spawn_local;

use crate::leptos_components::small_components::popup::show_popup;
use crate::vec_embed::recalc_all_pages;

#[component]
pub fn RecalcAllPagesButton() -> impl IntoView {
    view! {
        <button on:click=move |_| {
            show_popup("started recalc".to_string());
            spawn_local(async move {
                match recalc_all_pages().await {
                    Ok(()) => show_popup("recalc all pages done".to_string()),
                    Err(e) => {
                        log!("recalc all pages failed: {e}");
                        show_popup(format!("recalc all pages failed: {e}"));
                    }
                }
            });
        }>"recalc all pages"</button>
    }
}
