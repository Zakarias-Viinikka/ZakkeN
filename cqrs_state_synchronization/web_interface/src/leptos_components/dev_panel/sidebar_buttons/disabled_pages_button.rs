use leptos::prelude::*;
use leptos_router::hooks::use_navigate;

#[component]
pub fn DisabledPagesButton() -> impl IntoView {
    let navigate = use_navigate();
    view! {
        <button on:click=move |_| {
            navigate("/disabled_pages", Default::default());
        }>"disabled pages"</button>
    }
}
