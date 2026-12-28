use leptos::prelude::*;
use leptos::task::spawn_local;
use leptos_router::hooks::use_navigate;

use crate::complex_state::close_special_menu;
use crate::db::reads_wrapper::search::search_page_titles;
use crate::leptos_components::small_components::popup::show_popup;
use crate::templates::{SHARED_TEMPLATE_TITLE_PREFIX, main_for_making_a_page_from_a_template};

#[component]
pub fn TemplateMenu() -> impl IntoView {
    let navigate = use_navigate();
    // (name, page_id)
    let templates = RwSignal::new(Vec::<(String, String)>::new());

    spawn_local(async move {
        match search_page_titles("").await {
            Ok(pages) => {
                let found = pages
                    .into_iter()
                    .filter_map(|p| {
                        p.title
                            .strip_prefix(SHARED_TEMPLATE_TITLE_PREFIX)
                            .map(|name| (name.to_string(), p.page_id.clone()))
                    })
                    .collect();
                let _ = templates.try_set(found);
            }
            Err(e) => show_popup(format!("could not list templates: {e:?}")),
        }
    });

    let navigate_to_maker = navigate.clone();

    view! {
        <button on:click=move |_| {
            close_special_menu();
            navigate_to_maker("/MakeTemplate", Default::default());
        }>"make a template"</button>
        <br/>
        {move || {
            templates
                .get()
                .into_iter()
                .map(|(name, page_id)| {
                    let navigate_use = navigate.clone();
                    let navigate_edit = navigate.clone();
                    let id_to_use = page_id.clone();
                    view! {
                        <button on:click=move |_| {
                            let navigate = navigate_use.clone();
                            let template_id = id_to_use.clone();
                            close_special_menu();
                            spawn_local(async move {
                                match main_for_making_a_page_from_a_template(template_id).await {
                                    Ok(id) => navigate(&format!("/MainContent/{id}"), Default::default()),
                                    Err(e) => show_popup(format!("could not use the template: {e:?}")),
                                }
                            });
                        }>{name}</button>
                        <button on:click=move |_| {
                            close_special_menu();
                            navigate_edit(&format!("/MainContent/{page_id}"), Default::default());
                        }>"edit"</button>
                        <br/>
                    }
                })
                .collect_view()
        }}
    }
}
