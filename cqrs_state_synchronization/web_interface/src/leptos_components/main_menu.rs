use crate::leptos_components::action_buttons::edit_title_menu::EditTitleMenu;
use crate::leptos_components::new_page_popup::NewPagePopup;
use crate::{
    complex_state::LocalPages,
    db::reads_wrapper::menu::get_all_menu_pages,
    leptos_components::{
        action_buttons::{
            disable_page_button::DisablePageButton, edit_title_button::EditMenu,
            edit_title_button::EditTitleButton,
        },
        dev_panel::sidebar::SidebarContainer,
        search_bar::SearchBar,
        small_components::popup::show_popup,
    },
    owner_of_interacting_with_server::MENU_TICK,
};
use leptos::{logging::log, prelude::*, reactive::spawn_local};
use leptos_meta::Stylesheet;
use leptos_router::components::A;

#[component]
pub fn MainMenu() -> impl IntoView {
    let (local_pages, local_pages_set) = create_local_pages();
    let new_page_open = RwSignal::new(false);
    let close_new_page = Callback::new(move |_: ()| new_page_open.set(false));
    let scv = RwSignal::new(false);
    let edit_menu = RwSignal::new(EditMenu {
        title: None,
        page_id: None,
        visible: false,
    });
    view! {


        <SidebarContainer/>

        <SearchBar search_cmp_visible=scv/>
        <div id="menu_container">
            //<A href="/DbGui">"ORM"</A> <br />
            <div id="menu_new_page_row">
                <button
                    id="new_page_button"
                    title="New page"
                    on:click=move |_| new_page_open.set(true)
                >
                    "+ New page"
                </button>
            </div>
            <For
                each=move || local_pages.get().into_iter().filter(|p| !p.is_disabled)
                key=|list_item| (list_item.db_id.clone(), list_item.title.clone())
                let(list_item)
            >
                <div class="select_page_to_go_to" style="display: flex; align-items: center; gap: 8px;">
                    <EditTitleButton
                        edit_menu=edit_menu
                        page_id=list_item.page_id.clone()
                        title=list_item.title.clone()
                    />
                    <A href=format!("/MainContent/{}", list_item.page_id)>
                        <button class="title_button">
                            <span>
                                {list_item.title}
                            </span>
                        </button>
                    </A>
                    <DisablePageButton
                        page_id=list_item.page_id.clone()
                        local_pages_set=local_pages_set
                    />
                </div>
            </For>
        </div>
        {move || view! {
            <Show when=move || edit_menu.get().visible>
                <EditTitleMenu edit_menu=edit_menu />
            </Show>
        }}
        {move || {
            if !new_page_open.get() {
                return None;
            }
            Some(view! { <NewPagePopup on_dismiss=close_new_page /> })
        }}
    }
}

fn create_local_pages() -> (ReadSignal<Vec<LocalPages>>, WriteSignal<Vec<LocalPages>>) {
    let (local_pages, local_pages_set) = signal(Vec::<LocalPages>::new());
    let latest = RwSignal::new(0u32);

    Effect::new(move |_| {
        let _ = MENU_TICK.get();
        latest.update(|n| *n = n.wrapping_add(1));
        let my_token = latest.get_untracked();
        spawn_local(async move {
            match get_all_menu_pages().await {
                Ok(pages) => {
                    if latest.try_get_untracked() == Some(my_token) {
                        let _ = local_pages_set.try_set(pages);
                    }
                }
                Err(e) => {
                    log!("get_all_menu_pages failed: {:?}", e);
                    show_popup(format!("get_all_menu_pages failed: {:?}", e));
                }
            }
        });
    });

    (local_pages, local_pages_set)
}
