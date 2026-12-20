use leptos::prelude::*;
use leptos::task::spawn_local;

use crate::db::cached_ids::current_session_id;
use crate::db::ui_ops::change_main_menu_status;
use crate::leptos_components::action_buttons::edit_title_button::EditMenu;
use crate::leptos_components::small_components::popup::show_popup;

#[component]
pub fn RemoveFromMenuButton(edit_menu: RwSignal<EditMenu>) -> impl IntoView {
    view! {
        <button
            class="etm-btn"
            on:click=move |_| {
                let Some(page_id) = edit_menu.get_untracked().page_id else {
                    return;
                };
                spawn_local(async move {
                    match change_main_menu_status(page_id, false, current_session_id()).await {
                        Ok(()) => edit_menu.update(|em| em.visible = false),
                        Err(e) => show_popup(format!("Error: {:?}", e)),
                    }
                });
            }
        >"Remove from menu"</button>
    }
}
