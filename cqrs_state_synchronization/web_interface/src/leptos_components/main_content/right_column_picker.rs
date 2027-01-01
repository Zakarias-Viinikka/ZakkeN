use leptos::prelude::*;

use crate::complex_state::LocalPages;
use crate::db::reads_wrapper::menu::get_all_menu_pages;
use crate::leptos_components::search_bar::SearchBar;
use crate::leptos_components::small_components::popup::show_popup;
use crate::page_state::OpenPages;

/// The right column before a page is picked: the search box, then the main menu pages.
#[component]
pub fn RightColumnPicker() -> impl IntoView {
    let open = expect_context::<OpenPages>();
    let search_open = RwSignal::new(false);
    let pages = RwSignal::new(Vec::<LocalPages>::new());
    let on_pick = Callback::new(move |page_id: String| open.open_right(page_id));

    leptos::task::spawn_local(async move {
        match get_all_menu_pages().await {
            Ok(found) => {
                let _ = pages.try_set(found);
            }
            Err(e) => show_popup(format!("couldn't list pages: {e:?}")),
        }
    });

    view! {
        <div class="mc_picker">
            <SearchBar search_cmp_visible=search_open on_pick=on_pick />
            <div class="mc_picker_list">
                {move || {
                    pages
                        .get()
                        .into_iter()
                        .filter(|p| !p.is_disabled && p.page_id != open.page1.page_id.get())
                        .map(|p| {
                            let id = p.page_id.clone();
                            view! {
                                <button class="mc_picker_page" on:click=move |_| on_pick.run(id.clone())>
                                    {p.title}
                                </button>
                            }
                        })
                        .collect_view()
                }}
            </div>
        </div>
    }
}