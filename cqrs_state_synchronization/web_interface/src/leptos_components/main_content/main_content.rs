use leptos::prelude::*;
use leptos_router::components::A;

use crate::bbox_main_content_container::{DragReorderContainer, PageInput};
use crate::complex_state::APP_LOCKED;
use crate::page_state::OpenPages;

use super::background_activity_indicator::BackgroundActivityIndicator;
use super::callbacks;
use super::page_loading_logic;

const BACK_ARROW_SVG: &str = r#"<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" xmlns="http://www.w3.org/2000/svg"><path d="M19 12H5"/><path d="M12 19l-7-7 7-7"/></svg>"#;

#[component]
pub fn MainContent() -> impl IntoView {
    let open = expect_context::<OpenPages>();

    page_loading_logic::install_load_effects(open.page1);

    let pages_for_ui = Signal::derive(move || {
        let pid = open.page1.page_id.get();
        if pid.is_empty() {
            Vec::new()
        } else {
            vec![PageInput { page_id: pid }]
        }
    });

    let blocks_for_ui = Signal::derive(move || open.page1.blocks.get());

    let on_move = callbacks::on_move::install(open);
    let on_move_group = callbacks::on_move_group::install(open);
    let on_block_input = callbacks::on_block_input::install(open);
    let on_delete_request = callbacks::on_delete_request::install(open);
    let on_merge_with_above = callbacks::on_merge_with_above::install(open);
    let on_split = callbacks::on_split::install(open);
    let on_navigate = callbacks::on_navigate::install(open);

    view! {
        <style>{include_str!("main_content.css")}</style>
        <div
            class="mc_root"
            style=move || {
                if APP_LOCKED.get() {
                    "background-color: #4a1a1a; color: #ffffff; min-height: 100vh;"
                } else {
                    "min-height: 100vh;"
                }
            }
        >
            <div class="mc_back" title="Back to menu">
                <A href="/Menu">
                    <span class="mc_back_icon" inner_html=BACK_ARROW_SVG></span>
                </A>
            </div>
            <BackgroundActivityIndicator />
            <DragReorderContainer
                pages=pages_for_ui
                blocks=blocks_for_ui
                on_move=on_move
                on_move_group=on_move_group
                on_block_input=on_block_input
                on_delete_request=on_delete_request
                on_merge_with_above=on_merge_with_above
                on_split=on_split
                on_navigate=on_navigate
            />
        </div>
    }
}
