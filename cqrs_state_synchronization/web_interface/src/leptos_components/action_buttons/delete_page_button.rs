use leptos::prelude::*;
use leptos::task::spawn_local;

use crate::db::cached_ids::current_session_id;
use crate::db::ui_ops::disable_page;
use crate::leptos_components::action_buttons::edit_title_button::EditMenu;
use crate::leptos_components::small_components::popup::show_popup;

#[component]
pub fn DeletePageButton(edit_menu: RwSignal<EditMenu>) -> impl IntoView {
    view! {
        <button
            class="etm-btn etm-btn-danger"
            on:click=move |_| {
                let Some(page_id) = edit_menu.get_untracked().page_id else {
                    return;
                };
                spawn_local(async move {
                    match disable_page(page_id, current_session_id()).await {
                        Ok(()) => {
                            // disable_page doesn't refetch the menu, the caller does.
                            crate::owner_of_interacting_with_server::MENU_TICK
                                .update(|n| *n = n.wrapping_add(1));
                            edit_menu.update(|em| em.visible = false);
                        }
                        Err(e) => show_popup(format!("Error: {:?}", e)),
                    }
                });
            }
        >"Delete page"</button>
    }
}
