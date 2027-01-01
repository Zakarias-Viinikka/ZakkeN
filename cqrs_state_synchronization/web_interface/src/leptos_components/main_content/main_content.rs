use leptos::prelude::*;
use leptos_router::components::A;

use crate::bbox_main_content_container::{DragReorderContainer, PageInput};
use crate::complex_state::APP_LOCKED;
use crate::page_state::OpenPages;
use super::right_column_picker::RightColumnPicker;

use super::background_activity_indicator::BackgroundActivityIndicator;
use super::callbacks;
use super::page_loading_logic;

const BACK_ARROW_SVG: &str = r#"<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" xmlns="http://www.w3.org/2000/svg"><path d="M19 12H5"/><path d="M12 19l-7-7 7-7"/></svg>"#;

#[component]
pub fn MainContent() -> impl IntoView {
    let open = expect_context::<OpenPages>();

    page_loading_logic::install_load_effects(open.page1);
    page_loading_logic::install_load_effects(open.page2);

    let pages_for_ui = Signal::derive(move || {
        let pid = open.page1.page_id.get();
        if pid.is_empty() {
            return Vec::new();
        }
        let mut pages = vec![PageInput { page_id: pid }];
        let right = open.page2.page_id.get();
        if !right.is_empty() {
            pages.push(PageInput { page_id: right });
        }
        pages
    });

    let blocks_for_ui = Signal::derive(move || {
        let mut blocks = open.page1.blocks.get();
        blocks.extend(open.page2.blocks.get());
        blocks
    });

    let picking = move || open.two_pages.get() && open.page2.page_id.get().is_empty();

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
            <nav class="mc_panel">
                <div class="mc_back" title="Back to menu">
                    <A href="/Menu">
                        <span class="mc_back_icon" inner_html=BACK_ARROW_SVG></span>
                        "Menu"
                    </A>
                </div>
                <button
                    class="mc_panel_btn"
                    on:click=move |_| {
                        let on = !open.two_pages.get_untracked();
                        open.two_pages.set(on);
                        if !on {
                            open.close_right();
                        }
                    }
                >
                    {move || if open.two_pages.get() { "One page" } else { "Two pages" }}
                </button>
                <button
                    class="mc_panel_btn"
                    hidden=move || open.page2.page_id.get().is_empty()
                    on:click=move |_| open.close_right()
                >
                    "Change right page"
                </button>
            </nav>
            <BackgroundActivityIndicator />
            <div class="mc_locked_label" hidden=move || !APP_LOCKED.get()>"Locked"</div>
            <CtrlEHint />
            <div class="mc_columns" class:mc_columns_picking=picking>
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
                <Show when=picking>
                    <RightColumnPicker />
                </Show>
            </div>
        </div>
    }
}

const CTRL_E_HINT_SEEN_KEY: &str = "ctrl_e_hint_seen";

/// Shows once ever, after 5 idle seconds on a page. Any input hides it.
#[component]
fn CtrlEHint() -> impl IntoView {
    let storage = || web_sys::window().and_then(|w| w.local_storage().ok().flatten());
    if storage()
        .and_then(|s| s.get_item(CTRL_E_HINT_SEEN_KEY).ok().flatten())
        .is_some()
    {
        return None;
    }

    let visible = RwSignal::new(false);
    let shown = StoredValue::new(false);
    let timer = StoredValue::new(None::<TimeoutHandle>);
    let on_activity = move || {
        if let Some(t) = timer.get_value() {
            t.clear();
        }
        if shown.get_value() {
            visible.set(false);
            return;
        }
        let show = move || {
            shown.set_value(true);
            visible.set(true);
            if let Some(s) = storage() {
                let _ = s.set_item(CTRL_E_HINT_SEEN_KEY, "true");
            }
        };
        timer.set_value(set_timeout_with_handle(show, std::time::Duration::from_secs(5)).ok());
    };
    on_activity();

    let keys = window_event_listener(leptos::ev::keydown, move |_| on_activity());
    let moves = window_event_listener(leptos::ev::mousemove, move |_| on_activity());
    let clicks = window_event_listener(leptos::ev::mousedown, move |_| on_activity());
    on_cleanup(move || {
        if let Some(Some(t)) = timer.try_get_value() {
            t.clear();
        }
        keys.remove();
        moves.remove();
        clicks.remove();
    });

    Some(view! { <div class="mc_hint" hidden=move || !visible.get()>"Ctrl+E: menu"</div> })
}
