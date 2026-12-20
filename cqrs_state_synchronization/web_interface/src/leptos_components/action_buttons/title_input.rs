use leptos::{html, prelude::*};
use leptos::task::spawn_local;

use crate::db::ui_ops::edit_title;
use crate::leptos_components::action_buttons::edit_title_button::EditMenu;
use crate::leptos_components::small_components::popup::show_popup;

#[component]
pub fn TitleInput(edit_menu: RwSignal<EditMenu>) -> impl IntoView {
    let input_ref = NodeRef::<html::Input>::new();

    // The panel mounts fresh each time the popup opens, so the starting text
    // goes in once. After that the field is the user's.
    Effect::new(move |_| {
        let Some(el) = input_ref.get() else {
            return;
        };
        el.set_value(&edit_menu.with_untracked(|em| em.title.clone()).unwrap_or_default());
        if let Err(e) = el.focus() {
            leptos::logging::error!("TitleInput: focus: {e:?}");
        }
    });

    view! {
        <input
            node_ref=input_ref
            class="etm-input"
            type="text"
            placeholder="Page title"
            on:input:target=move |ev| {
                let Some(page_id) = edit_menu.get_untracked().page_id else {
                    return;
                };
                let new_title = ev.target().value();
                spawn_local(async move {
                    if let Err(e) = edit_title(page_id, new_title).await {
                        show_popup(format!("Error: {:?}", e));
                    }
                });
            }
        />
    }
}
