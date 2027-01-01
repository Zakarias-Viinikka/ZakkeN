//! Search for the main menu. An inline box, and a panel that takes over the
//! screen with the two searches side by side: "direct match" and "semantic
//! match". Direct search runs `search_blocks` (fts5 over block content) and
//! shows the hits under the direct input. Semantic search embeds the query and
//! scores it against every page's stored vec_embed, showing page id and score.
use leptos::task::spawn_local;
use leptos::{ev, html, prelude::*};
use leptos_meta::Stylesheet;
use leptos_router::components::A;

use crate::db::reads_wrapper::search::{get_titles_for_page_ids, search_blocks};
use crate::leptos_components::small_components::popup::show_popup;
use crate::vec_embed::{SemanticSearchHit, semantic_search};

const CSS: &str = r#"
.sb-inline { max-width: 600px; margin: 0 auto 12px auto; padding: 0 16px; font-family: 'SF Mono', 'JetBrains Mono', 'Fira Code', Consolas, monospace; }
.sb-inline-input { box-sizing: border-box; width: 100%; background: #1c1f26; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 13px; padding: 10px 14px; outline: none; }
.sb-inline-input:focus { border-color: #6a6d74; }
.sb-inline-input::placeholder { color: #555a63; }

.sb-overlay { position: fixed; inset: 0; z-index: 100; background: rgba(10, 14, 24, 0.85); display: flex; align-items: flex-start; justify-content: center; padding: 80px 24px 24px; box-sizing: border-box; animation: sb-fade-in 160ms ease both; font-family: 'SF Mono', 'JetBrains Mono', 'Fira Code', Consolas, monospace; }
@keyframes sb-fade-in { from { opacity: 0; } to { opacity: 1; } }
.sb-panel { position: relative; width: min(960px, 100%); min-height: 60vh; display: flex; flex-direction: column; background: #1c2433; border: 1px solid #2c303a; border-radius: 14px; padding: 24px; color: #d8dce3; box-shadow: 0 24px 48px -18px rgba(0, 0, 0, 0.75); animation: sb-rise 180ms cubic-bezier(0.22, 1, 0.36, 1) both; }
@keyframes sb-rise { from { opacity: 0; transform: translateY(10px) scale(0.97); } to { opacity: 1; transform: none; } }
.sb-close { position: absolute; top: 14px; right: 14px; background: transparent; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 13px; line-height: 1; padding: 6px 10px; cursor: pointer; }
.sb-close:hover { border-color: #6a6d74; }
.sb-columns { display: flex; gap: 24px; }
.sb-column { flex: 1; min-width: 0; display: flex; flex-direction: column; gap: 10px; }
.sb-title { font-size: 12px; font-weight: 600; letter-spacing: 1px; text-transform: uppercase; color: #555a63; }
.sb-input { box-sizing: border-box; width: 100%; background: #161a21; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 15px; padding: 9px 10px; outline: none; }
.sb-input:focus { border-color: #6a6d74; }
.sb-input::placeholder { color: #555a63; }
.sb-slider-row { display: flex; align-items: center; gap: 10px; margin-top: 14px; font-size: 12px; color: #555a63; }
.sb-slider { flex: 1; accent-color: #6a6d74; }
.sb-search-content { display: flex; flex-direction: column; gap: 24px; margin-top: 18px; min-height: 0; }
.sb-results { width: 100%; min-width: 0; max-height: 50vh; overflow-y: auto; display: flex; flex-direction: column; gap: 6px; }
.sb-result { background: #161a21; border: 1px solid #2c303a; border-radius: 6px; padding: 8px 10px; font-size: 13px; color: #d8dce3; white-space: pre-wrap; word-break: break-word; }
.sb-result-row { display: flex; gap: 8px; align-items: flex-start; }
.sb-score { flex: none; font-size: 11px; color: #555a63; }
.sb-result-body { display: flex; flex-direction: column; gap: 4px; min-width: 0; }
.sb-result-title { font-weight: 600; }
.sb-results a { text-decoration: none; color: inherit; }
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
pub fn SearchBar(
    search_cmp_visible: RwSignal<bool>,
    /// Gets the page id when a result is clicked. Without it a result is a link.
    #[prop(optional)]
    on_pick: Option<Callback<String>>,
) -> impl IntoView {
    let query = RwSignal::new(String::new());
    let direct_results = install_direct_search(query);
    let semantic_query = RwSignal::new(String::new());
    let semantic_results = install_semantic_search(semantic_query);
    let slider_value = RwSignal::new(0.05_f64);
    let direct_input: NodeRef<html::Input> = NodeRef::new();
    let semantic_input: NodeRef<html::Input> = NodeRef::new();
    let inline_input: NodeRef<html::Input> = NodeRef::new();
    Effect::new(move |_| {
        if let Some(input) = inline_input.get() {
            if let Err(err) = input.focus() {
                leptos::logging::error!("Failed to focus inline input: {err:?}");
            }
        }
    });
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
                        node_ref=inline_input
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
                                prop:value=move || semantic_query.get()
                                on:input=move |ev| semantic_query.set(event_target_value(&ev))
                            />
                        </div>
                    </div>
                    <div class="sb-slider-row">
                        <span>{move || format!("{:.2}", slider_value.get())}</span>
                        <input
                            class="sb-slider"
                            type="range"
                            min="0"
                            max="0.5"
                            step="0.01"
                            prop:value=move || slider_value.get().to_string()
                            on:input=move |ev| {
                                if let Ok(v) = event_target_value(&ev).parse::<f64>() {
                                    slider_value.set(v);
                                }
                            }
                        />
                    </div>
                    <div class="sb-search-content">
                        <div class="sb-results">
                            <For
                                each=move || combined_results(direct_results, semantic_results, slider_value)
                                key=|hit| (hit.page_id.clone(), hit.title.clone(), hit.text.clone())
                                let(hit)
                            >
                                {result_row(hit, on_pick, search_cmp_visible)}
                            </For>
                        </div>
                    </div>
                </div>
            </div>
        </Show>
    }
}

/// Direct search: an Effect that re-runs `search_blocks` on every query change
/// and drops answers that arrive late. Returns the hits signal for the view.
fn install_direct_search(query: RwSignal<String>) -> RwSignal<Vec<DirectHit>> {
    let direct_results: RwSignal<Vec<DirectHit>> = RwSignal::new(Vec::new());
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
            let hits = match search_blocks(&typed).await {
                Ok(hits) => hits,
                Err(e) => {
                    leptos::logging::error!(
                        "err_msg=search_blocks failed: {e:?}, method=install_direct_search, \
                         file=leptos_components/search_bar.rs"
                    );
                    show_popup(format!("search_blocks failed: {e:?}"));
                    return;
                }
            };
            let page_ids: Vec<String> = hits.iter().map(|h| h.page_id.clone()).collect();
            let titles = match get_titles_for_page_ids(page_ids).await {
                Ok(titles) => titles,
                Err(e) => {
                    leptos::logging::error!(
                        "err_msg=get_titles_for_page_ids failed: {e:?}, method=install_direct_search, \
                         file=leptos_components/search_bar.rs"
                    );
                    show_popup(format!("get_titles_for_page_ids failed: {e:?}"));
                    return;
                }
            };
            let direct_hits: Vec<DirectHit> = hits
                .into_iter()
                .map(|hit| DirectHit {
                    title: titles
                        .get(&hit.page_id)
                        .cloned()
                        .unwrap_or_else(|| hit.page_id.clone()),
                    page_id: hit.page_id,
                    content: hit.content,
                })
                .collect();
            if latest.try_get_untracked() == Some(my_token) {
                direct_results.try_set(direct_hits);
            }
        });
    });
    direct_results
}

/// Semantic search: an Effect that re-runs `semantic_search` on every query
/// change and drops answers that arrive late. Returns the hits signal for the view.
fn install_semantic_search(query: RwSignal<String>) -> RwSignal<Vec<SemanticSearchHit>> {
    let results: RwSignal<Vec<SemanticSearchHit>> = RwSignal::new(Vec::new());
    let latest = RwSignal::new(0u32);
    Effect::new(move |_| {
        let typed = query.get();
        latest.update(|n| *n = n.wrapping_add(1));
        let my_token = latest.get_untracked();
        if typed.trim().is_empty() {
            results.set(Vec::new());
            return;
        }
        spawn_local(async move {
            match semantic_search(typed).await {
                Ok(hits) => {
                    if latest.try_get_untracked() == Some(my_token) {
                        results.try_set(hits);
                    }
                }
                Err(e) => {
                    leptos::logging::error!(
                        "err_msg=semantic_search failed: {e}, method=install_semantic_search, \
                         file=leptos_components/search_bar.rs"
                    );
                    show_popup(format!("semantic_search failed: {e}"));
                }
            }
        });
    });
    results
}

#[derive(Clone)]
struct DirectHit {
    page_id: String,
    title: String,
    content: String,
}

#[derive(Clone)]
struct CombinedResult {
    page_id: String,
    title: String,
    text: Option<String>,
    score: Option<f32>,
}

/// Direct hits first, then semantic hits above the slider threshold, skipping
/// pages that already appeared as a direct hit. Every result that has a
/// semantic score gets it, direct ones included.
fn combined_results(
    direct_results: RwSignal<Vec<DirectHit>>,
    semantic_results: RwSignal<Vec<SemanticSearchHit>>,
    slider_value: RwSignal<f64>,
) -> Vec<CombinedResult> {
    let threshold = slider_value.get() as f32;
    let semantic_hits = semantic_results.get();
    let semantic_scores: std::collections::HashMap<String, f32> = semantic_hits
        .iter()
        .map(|h| (h.page_id.clone(), h.score))
        .collect();
    let direct = direct_results.get();
    let mut seen_pages: std::collections::HashSet<String> = std::collections::HashSet::new();
    let mut combined = Vec::new();
    for hit in &direct {
        seen_pages.insert(hit.page_id.clone());
        combined.push(CombinedResult {
            page_id: hit.page_id.clone(),
            title: hit.title.clone(),
            text: if hit.content == hit.title {
                None
            } else {
                Some(hit.content.clone())
            },
            score: semantic_scores
                .get(&hit.page_id)
                .copied()
                .filter(|s| *s >= 0.0),
        });
    }
    for hit in semantic_hits {
        if hit.score < threshold || seen_pages.contains(&hit.page_id) {
            continue;
        }
        combined.push(CombinedResult {
            page_id: hit.page_id.clone(),
            title: hit.title.clone(),
            text: None,
            score: Some(hit.score),
        });
    }
    combined
}

fn result_row(
    hit: CombinedResult,
    on_pick: Option<Callback<String>>,
    search_cmp_visible: RwSignal<bool>,
) -> AnyView {
    let page_id = hit.page_id.clone();
    let body = view! {
        <div class="sb-result sb-result-row">
            {hit.score.map(|s| view! { <span class="sb-score">{format!("{s:.2}")}</span> })}
            <div class="sb-result-body">
                <div class="sb-result-title">{hit.title}</div>
                {hit.text.map(|t| view! { <div>{t}</div> })}
            </div>
        </div>
    };
    match on_pick {
        Some(on_pick) => view! {
            <div
                style="cursor: pointer;"
                on:click=move |_| {
                    search_cmp_visible.set(false);
                    on_pick.run(page_id.clone());
                }
            >
                {body}
            </div>
        }
        .into_any(),
        None => view! { <A href=format!("/MainContent/{}", page_id)>{body}</A> }.into_any(),
    }
}
