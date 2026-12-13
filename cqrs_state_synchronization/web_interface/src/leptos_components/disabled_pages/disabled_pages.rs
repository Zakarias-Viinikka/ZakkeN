//! Caller pov: the `/disabled_pages` route, reached from the dev sidebar.
//!
//! Every disabled page, split the same way the mirror splits them:
//! `is_part_of_main_menu_page` for the first box, everything else in the second.
//! Rows in the main-menu box carry an eye that enables the page again; the
//! other box lists only.

use leptos::prelude::*;
use leptos::task::spawn_local;
use leptos_router::components::A;

use crate::complex_state::LocalPages;
use crate::db::cached_ids::current_session_id;
use crate::db::reads_wrapper::disabled_pages::get_all_disabled_pages;
use crate::db::ui_ops::enable_page;
use crate::leptos_components::small_components::popup::show_popup;

mod css_stuff {
    pub const PAGE: &str = "padding: 24px; font-family: 'SF Mono', 'JetBrains Mono', \
'Fira Code', Consolas, monospace; color: #d8dce3;";
    pub const HEADER: &str = "margin: 24px 0 8px 0; font-size: 12px; font-weight: 600; \
letter-spacing: 0.08em; color: #5fd0b8;";
    pub const BOX: &str = "border: 1px solid #2c303a; border-radius: 8px; background: #1c1f26; \
overflow: hidden;";
    pub const ROW: &str = "display: flex; align-items: center; gap: 8px; padding: 10px 14px; \
font-size: 13px; border-top: 1px solid #2c303a;";
    pub const ROW_TITLE: &str = "flex: 1;";
    pub const EMPTY: &str = "padding: 10px 14px; font-size: 13px; color: #555a63;";
    pub const EYE: &str = "background: transparent; border: none; color: #555a63; cursor: pointer; \
display: inline-flex; align-items: center; justify-content: center; padding: 4px 8px; margin: 0;";
}

const EYE_IMG: &str = r#"<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" xmlns="http://www.w3.org/2000/svg"><path d="M1 12s4-8 11-8 11 8 11 8-4 8-11 8-11-8-11-8z"></path><circle cx="12" cy="12" r="3"></circle></svg>"#;

#[component]
pub fn DisabledPagesPage() -> impl IntoView {
    let (main_menu_pages, set_main_menu_pages) = signal(Vec::<LocalPages>::new());
    let (other_pages, set_other_pages) = signal(Vec::<LocalPages>::new());

    // Bumped after an enable so the page re-reads without a reload.
    let (reload, set_reload) = signal(0u32);

    Effect::new(move |_| {
        let _ = reload.get();
        spawn_local(async move {
            match get_all_disabled_pages().await {
                Ok(pages) => {
                    set_main_menu_pages.set(pages.in_main_menu);
                    set_other_pages.set(pages.not_in_main_menu);
                }
                Err(e) => show_popup(format!("get_all_disabled_pages failed: {:?}", e)),
            }
        });
    });

    let on_enable = move |page_id: String| {
        spawn_local(async move {
            match enable_page(page_id, current_session_id()).await {
                Ok(()) => set_reload.update(|n| *n = n.wrapping_add(1)),
                Err(e) => show_popup(format!("Error: {:?}", e)),
            }
        });
    };

    view! {
        <div style=css_stuff::PAGE>
            <h2>"Disabled Pages"</h2>
            <A href="/Menu">"back to menu"</A>

            <h3 style=css_stuff::HEADER>"main menu pages"</h3>
            {move || disabled_page_box(
                main_menu_pages.get(),
                "No disabled page is in the main menu.",
                true,
                on_enable,
            )}

            <h3 style=css_stuff::HEADER>"other pages"</h3>
            {move || disabled_page_box(
                other_pages.get(),
                "No disabled page outside the main menu.",
                false,
                on_enable,
            )}
        </div>
    }
}

fn disabled_page_box(
    pages: Vec<LocalPages>,
    empty_text: &str,
    with_eye: bool,
    on_enable: impl Fn(String) + Copy + 'static,
) -> impl IntoView {
    if pages.is_empty() {
        return view! {
            <div style=css_stuff::BOX>
                <div style=css_stuff::EMPTY>{empty_text.to_string()}</div>
            </div>
        }
        .into_any();
    }
    view! {
        <div style=css_stuff::BOX>
            {pages
                .into_iter()
                .map(|page| {
                    let title = if page.title.is_empty() {
                        "Untitled".to_string()
                    } else {
                        page.title
                    };
                    let page_id = page.page_id.clone();
                    let eye = if with_eye {
                        Some(
                            view! {
                                <button
                                    class="peek_button"
                                    style=css_stuff::EYE
                                    inner_html=EYE_IMG
                                    on:click=move |_| on_enable(page_id.clone())
                                ></button>
                            },
                        )
                    } else {
                        None
                    };
                    view! {
                        <div class="disabled_pages_row" style=css_stuff::ROW>
                            <span style=css_stuff::ROW_TITLE>{title}</span>
                            {eye}
                        </div>
                    }
                })
                .collect_view()}
        </div>
    }
    .into_any()
}