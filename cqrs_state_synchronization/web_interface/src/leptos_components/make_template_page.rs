use leptos::prelude::*;
use leptos::task::spawn_local;
use leptos_router::components::A;
use leptos_router::hooks::use_navigate;

use crate::leptos_components::small_components::popup::show_popup;
use crate::templates::main_for_saving_a_new_template;

#[component]
pub fn MakeTemplatePage() -> impl IntoView {
    let navigate = use_navigate();
    let name = RwSignal::new(String::new());
    let title_pattern = RwSignal::new("{{date}} {{time}}".to_string());
    let body = RwSignal::new(String::new());
    let saving = RwSignal::new(false);

    let save = move |_| {
        let navigate = navigate.clone();
        saving.set(true);
        let name_now = name.get_untracked().trim().to_string();
        let pattern_now = title_pattern.get_untracked();
        let body_now = body.get_untracked();
        spawn_local(async move {
            match main_for_saving_a_new_template(name_now, pattern_now, body_now).await {
                Ok(id) => navigate(&format!("/MainContent/{id}"), Default::default()),
                Err(e) => {
                    let _ = saving.try_set(false);
                    show_popup(format!("could not save the template: {e:?}"));
                }
            }
        });
    };

    view! {
        <div style="display: flex; flex-direction: column; gap: 8px; max-width: 480px; margin: 40px auto; padding: 0 16px;">
            <A href="/Menu">"back to menu"</A>
            <h2>"Make a template"</h2>
            <label>"Template name"</label>
            <input
                type="text"
                placeholder="diary"
                prop:value=move || name.get()
                on:input=move |ev| name.set(event_target_value(&ev))
            />
            <label>"Title of new pages ({{date}} and {{time}} get filled in)"</label>
            <input
                type="text"
                prop:value=move || title_pattern.get()
                on:input=move |ev| title_pattern.set(event_target_value(&ev))
            />
            <label>"Body (one block per line)"</label>
            <textarea
                rows="10"
                prop:value=move || body.get()
                on:input=move |ev| body.set(event_target_value(&ev))
            ></textarea>
            <button
                disabled=move || saving.get() || name.get().trim().is_empty()
                on:click=save
            >"Save template"</button>
        </div>
    }
}
