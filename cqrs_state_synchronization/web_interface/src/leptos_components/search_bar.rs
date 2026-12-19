//! Search for the main menu. An inline box, and a panel that takes over the
//! screen with the two searches side by side: "direct match" and "semantic
//! match". Direct search runs `search_blocks` (fts5 over block content) and
//! shows the hits under the direct input. Semantic search is not built yet.
use leptos::task::spawn_local;
use leptos::{ev, html, prelude::*};
use leptos_meta::Stylesheet;

use crate::db::reads_wrapper::search::{BlockSearchHit, search_blocks};
use crate::leptos_components::small_components::popup::show_popup;

const CSS: &str = r#"
.sb-inline { max-width: 600px; margin: 0 auto 12px auto; padding: 0 16px; font-family: 'SF Mono', 'JetBrains Mono', 'Fira Code', Consolas, monospace; }
.sb-inline-input { box-sizing: border-box; width: 100%; background: #1c1f26; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 13px; padding: 10px 14px; outline: none; }
.sb-inline-input:focus { border-color: #5fd0b8; }
.sb-inline-input::placeholder { color: #555a63; }

.sb-overlay { position: fixed; inset: 0; z-index: 100; background: rgba(10, 14, 24, 0.85); display: flex; align-items: flex-start; justify-content: center; padding: 80px 24px 24px; box-sizing: border-box; animation: sb-fade-in 160ms ease both; font-family: 'SF Mono', 'JetBrains Mono', 'Fira Code', Consolas, monospace; }
@keyframes sb-fade-in { from { opacity: 0; } to { opacity: 1; } }
.sb-panel { position: relative; width: min(960px, 100%); min-height: 60vh; display: flex; flex-direction: column; background: #1c2433; border: 1px solid #2c303a; border-radius: 14px; padding: 24px; color: #d8dce3; box-shadow: 0 24px 48px -18px rgba(0, 0, 0, 0.75); animation: sb-rise 180ms cubic-bezier(0.22, 1, 0.36, 1) both; }
@keyframes sb-rise { from { opacity: 0; transform: translateY(10px) scale(0.97); } to { opacity: 1; transform: none; } }
.sb-close { position: absolute; top: 14px; right: 14px; background: transparent; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 13px; line-height: 1; padding: 6px 10px; cursor: pointer; }
.sb-close:hover { border-color: #5fd0b8; color: #5fd0b8; }
.sb-columns { display: flex; gap: 24px; }
.sb-column { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 10px; }
.sb-title { font-size: 12px; font-weight: 600; letter-spacing: 1px; text-transform: uppercase; color: #555a63; }
.sb-input { box-sizing: border-box; width: 100%; background: #161a21; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 15px; padding: 9px 10px; outline: none; }
.sb-input:focus { border-color: #5fd0b8; }
.sb-input::placeholder { color: #555a63; }
.sb-search-content { display: flex; gap: 24px; margin-top: 18px; min-height: 0; }
.sb-results { width: 50%; min-width: 0; max-height: 50vh; overflow-y: auto; display: flex; flex-direction: column; gap: 6px; }
.sb-result { background: #161a21; border: 1px solid #2c303a; border-radius: 6px; padding: 8px 10px; font-size: 13px; color: #d8dce3; white-space: pre-wrap; word-break: break-word; }
"#;

/// Esc closes the panel, left/right arrow switches between the two searches.
fn install_key_handle(
    search_cmp_visible: RwSignal<bool>,
    direct_input: NodeRef<html::Input>,
    semantic_input: NodeRef<html::Input>,
) {
    let handle = window_event_listener(ev::keydown, move |ev: ev::KeyboardEvent| {
        if !search_cmp_visible.get_untracked() {
            return;
        }
        match ev.key().as_str() {
            "Escape" => search_cmp_visible.set(false),
            "ArrowLeft" => {
                ev.prevent_default();
                if let Some(input) = direct_input.get() {
                    if let Err(err) = input.focus() {
                        leptos::logging::error!("Failed to focus input: {err:?}");
                    }
                }
            }
            "ArrowRight" => {
                ev.prevent_default();
                if let Some(input) = semantic_input.get() {
                    if let Err(err) = input.focus() {
                        leptos::logging::error!("Failed to focus input: {err:?}");
                    }
                }
            }
            _ => {}
        }
    });
    on_cleanup(move || handle.remove());
}

#[component]
pub fn SearchBar(search_cmp_visible: RwSignal<bool>) -> impl IntoView {
    let query = RwSignal::new(String::new());
    let direct_results = install_direct_search(query);
    let direct_input: NodeRef<html::Input> = NodeRef::new();
    let semantic_input: NodeRef<html::Input> = NodeRef::new();
    install_key_handle(search_cmp_visible, direct_input, semantic_input);
    //focus the direct match field when the panel opens
    Effect::new(move |_| {
        if !search_cmp_visible.get() {
            return;
        }
        if let Some(input) = direct_input.get() {
            if let Err(err) = input.focus() {
                leptos::logging::error!("Failed to focus input: {err:?}");
            }
        }
    });
    view! {
        <Stylesheet href="/css/main_menu.css" />
        <style>{CSS}</style>

        /*
        <Show
            when=move || random_number_1.get() == 0
            fallback=|| view! {"first number isn't one so i'm throwing a fit without even looking at the second one"}
        >
            <Show
                when=move || random_number_2.get() == 0
                fallback=|| view! {"first number was a one but second was a 0. I'm upset but i'll accept"}
            >
            "both numbers are 1 and life is great. don't reload the page or my fun will be ruined"
            </Show>
        </Show>
         */
        <Show when=move || search_cmp_visible.clone().get()
            fallback=move|| view!{
                <div class="sb-inline">
                    <input
                        class="sb-inline-input"
                        type="text"
                        placeholder="Search"
                        prop:value=move || query.get()
                        on:input=move |ev| {
                            query.set(event_target_value(&ev));
                            search_cmp_visible.set(true);
                        }
                    />
                </div>
            }
        >
            <div class="sb-inline">
                <input
                    class="sb-inline-input"
                    type="text"
                    placeholder="Search"
                    prop:value=move || query.get()
                    on:input=move |ev| query.set(event_target_value(&ev))
                />
            </div>
            <div class="sb-overlay">
                <div class="sb-panel" role="dialog" aria-modal="true">
                    <button
                        class="sb-close"
                        title="Close"
                        on:click=move |_| {
                            search_cmp_visible.set(false);
                        }
                    >"X"</button>
                    <div class="sb-columns">
                        <div class="sb-column">
                            <div class="sb-title">"Direct match"</div>
                            <input
                                node_ref=direct_input
                                class="sb-input"
                                type="text"
                                placeholder="Type to search"
                                prop:value=move || query.get()
                                on:input=move |ev| query.set(event_target_value(&ev))
                            />
                        </div>
                        <div class="sb-column">
                            <div class="sb-title">"Semantic match"</div>
                            <input
                                node_ref=semantic_input
                                class="sb-input"
                                type="text"
                                placeholder="Type to search"
                            />
                        </div>
                    </div>
                    <div class="sb-search-content">
                        <div class="sb-results">
                            <For
                                each=move || direct_results.get()
                                key=|hit| (hit.page_id.clone(), hit.content.clone())
                                let(hit)
                            >
                                <div class="sb-result">{hit.content}</div>
                            </For>
                        </div>
                        <div class="sb-results"></div>
                    </div>
                </div>
            </div>
        </Show>
    }
}

/// Direct search: an Effect that re-runs `search_blocks` on every query change
/// and drops answers that arrive late. Returns the hits signal for the view.
fn install_direct_search(query: RwSignal<String>) -> RwSignal<Vec<BlockSearchHit>> {
    let direct_results: RwSignal<Vec<BlockSearchHit>> = RwSignal::new(Vec::new());
    let latest = RwSignal::new(0u32);
    Effect::new(move |_| {
        let typed = query.get();
        latest.update(|n| *n = n.wrapping_add(1));
        let my_token = latest.get_untracked();
        if typed.trim().is_empty() {
            direct_results.set(Vec::new());
            return;
        }
        spawn_local(async move {
            match search_blocks(&typed).await {
                Ok(hits) => {
                    if latest.try_get_untracked() == Some(my_token) {
                        direct_results.try_set(hits);
                    }
                }
                Err(e) => {
                    leptos::logging::error!(
                        "err_msg=search_blocks failed: {e:?}, method=install_direct_search, \
                         file=leptos_components/search_bar.rs"
                    );
                    show_popup(format!("search_blocks failed: {e:?}"));
                }
            }
        });
    });
    direct_results
}
