//! The ONLY place that talks to the JS bridge (markdown_js/src/editor.js, built to
//! markdown_web_output/cm_bridge.js, loaded as a classic script by index.html).
//! Calls into JS: plain `extern "C"` fns.
//! Events out of JS: window CustomEvent "cm".
//! Everything outside this file sees typed Rust values, never JSON.
#![allow(dead_code)]
use std::collections::HashMap;

use leptos::html::Div;
use leptos::prelude::*;
use serde::{Deserialize, Serialize};
use wasm_bindgen::prelude::*;

use crate::markdown_conversion::edit::Change;

#[wasm_bindgen]
extern "C" {
    #[wasm_bindgen(js_namespace = cmBridge, js_name = createEditor)]
    fn js_create_editor(
        id: &str,
        container: &web_sys::Element,
        initial_text: &str,
        titles_json: &str,
    );

    #[wasm_bindgen(js_namespace = cmBridge, js_name = setText)]
    fn js_set_text(id: &str, new_text: &str);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = getText)]
    fn js_get_text(id: &str) -> String;

    #[wasm_bindgen(js_namespace = cmBridge, js_name = getSelection)]
    fn js_get_selection(id: &str) -> js_sys::Array;

    #[wasm_bindgen(js_namespace = cmBridge, js_name = setSelection)]
    fn js_set_selection(id: &str, anchor: u32, head: u32);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = focus)]
    fn js_focus(id: &str, edge: &str);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = focusKeepCaret)]
    fn js_focus_keep_caret(id: &str);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = setEditable)]
    fn js_set_editable(id: &str, editable: bool);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = setPlaceholder)]
    fn js_set_placeholder(id: &str, text: &str);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = setTitles)]
    fn js_set_titles(id: &str, titles_json: &str);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = setMarkers)]
    fn js_set_markers(id: &str, markers_json: &str);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = destroy)]
    fn js_destroy(id: &str);
}

/// Title info for wikilink widgets. Key in the map = page id.
#[derive(Clone, Debug, Serialize)]
pub struct PageTitle {
    pub title: String,
    pub disabled: bool,
}

fn titles_to_json(titles: &HashMap<String, PageTitle>) -> String {
    serde_json::to_string(titles).unwrap_or_else(|_| "{}".to_string())
}

/// Push text into the editor (minimal diff, caret kept, no echo event, not in undo history).
pub fn set_text(id: &str, text: &str) {
    js_set_text(id, text);
}

/// Current text of the editor.
pub fn get_text(id: &str) -> String {
    js_get_text(id)
}

/// (anchor, head), UTF-16 offsets.
pub fn get_selection(id: &str) -> (usize, usize) {
    let a = js_get_selection(id);
    let n = |i| a.get(i).as_f64().unwrap_or(0.0) as usize;
    (n(0), n(1))
}

pub fn set_selection(id: &str, anchor: usize, head: usize) {
    js_set_selection(id, anchor as u32, head as u32);
}

/// edge: "start" or "end". Moves the caret there and focuses the editor.
pub fn focus(id: &str, edge: &str) {
    js_focus(id, edge);
}

/// Focuses the editor and leaves the selection where it is.
pub fn focus_keep_caret(id: &str) {
    js_focus_keep_caret(id);
}

pub fn set_editable(id: &str, editable: bool) {
    js_set_editable(id, editable);
}

pub fn set_placeholder(id: &str, text: &str) {
    js_set_placeholder(id, text);
}

pub fn set_titles(id: &str, titles: &HashMap<String, PageTitle>) {
    js_set_titles(id, &titles_to_json(titles));
}

/// One marker badge to draw: which marker, and where.
#[derive(Clone, Debug, Serialize)]
pub struct MarkerBadge {
    /// "1" or "2".
    pub option: String,
    /// UTF-16 offset in the editor's own text.
    pub pos: usize,
}

/// The wire shape `decorations.js` reads back.
#[derive(Serialize)]
struct MarkerStateJson {
    positions: Vec<MarkerBadge>,
    highlight: Option<[usize; 2]>,
}

/// Everything one block's editor draws about markers: its own badges, and the
/// part of the marker selection that falls inside its text. Present even when
/// both are empty, so a block that already shows a badge can be told to drop it.
#[derive(Clone, Debug, Default, PartialEq, Eq)]
pub struct MarkerOverlay {
    pub badges: Vec<(String, usize)>,
    pub highlight: Option<(usize, usize)>,
}

/// Tell one editor which marker badges to draw and which range to highlight.
pub fn set_markers(id: &str, overlay: &MarkerOverlay) {
    let payload = MarkerStateJson {
        positions: overlay
            .badges
            .iter()
            .map(|(option, pos)| MarkerBadge {
                option: option.clone(),
                pos: *pos,
            })
            .collect(),
        highlight: overlay.highlight.map(|(from, to)| [from, to]),
    };
    match serde_json::to_string(&payload) {
        Ok(json) => js_set_markers(id, &json),
        Err(e) => leptos::logging::error!(
            "err_msg=could not serialize marker state: {e}, \
             method=set_markers, file=markdown_conversion/cm.rs"
        ),
    }
}

/// A user edit: changes in OLD-document coordinates plus the caret after the edit.
#[derive(Clone, Debug)]
pub struct Edit {
    pub changes: Vec<Change>,
    pub head: usize,
}

/// Events JS reports (wire format, private).
#[derive(Clone, Debug, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
enum CmEvent {
    Changes {
        id: String,
        changes: Vec<Change>,
        head: usize,
    },

    LinkClick {
        id: String,
        command: String,
        rest: String,
    },
    Selection {
        id: String,
        head: usize,
    },
}

impl CmEvent {
    fn id(&self) -> &str {
        match self {
            CmEvent::Changes { id, .. }
            | CmEvent::LinkClick { id, .. }
            | CmEvent::Selection { id, .. } => id,
        }
    }
}

/// One CodeMirror editor.
/// - `on_edit`: user edits (never Rust's own `set_text`).
/// - `on_ready`: called once the editor exists (safe to call set_* functions after that).
///
/// There is no `on_key` prop. Keys reach Rust through window capture
/// (`input_capture.js` -> "cm_input") and are applied by the page input executor.
#[component]
pub fn CmEditor(
    #[prop(into)] id: String,
    #[prop(into)] initial: String,
    on_edit: Callback<Edit>,
    #[prop(optional)] on_link_click: Option<Callback<(String, String)>>,
    #[prop(optional)] on_ready: Option<Callback<()>>,
    #[prop(optional)] on_caret_moved: Option<Callback<usize>>,
) -> impl IntoView {
    let host_ref = NodeRef::<Div>::new();
    // Titles are filled in after the editor is ready (see MarkdownConversion).
    let titles_json = "{}".to_string();

    // Create the editor the first time this block comes near the viewport, not
    // when it mounts.
    //
    // A page's editors are made one after another on the same thread that
    // renders it, at roughly 7-10 ms each. On a 40-block page that is 300+ ms
    // spent before the page is usable, and all of it for blocks the user cannot
    // see. A block that has not been built yet keeps its slot: the drag box
    // gives an unmeasured block UNMEASURED_HEIGHT, so the page lays out around it
    // and scrolling to it builds it.
    //
    // Observing, not polling: the observer fires once on the first crossing and
    // then disconnects. rootMargin builds a little ahead of the viewport so a
    // block is ready before it is scrolled to.
    {
        let id = id.clone();
        let initial = initial.clone();
        let created = std::rc::Rc::new(std::cell::Cell::new(false));
        let created_for_effect = created.clone();
        Effect::new(move |_| {
            let Some(div) = host_ref.get() else {
                return;
            };
            let el: &web_sys::Element = div.as_ref();
            let titles_for_build = titles_json.clone();
            let build = {
                let id = id.clone();
                let initial = initial.clone();
                let el = el.clone();
                let created = created_for_effect.clone();
                let titles_json = titles_for_build.clone();
                std::rc::Rc::new(move || {
                    if created.replace(true) {
                        return;
                    }
                    js_create_editor(&id, &el, &initial, &titles_json);
                    if let Some(cb) = on_ready {
                        cb.run(());
                    }
                })
            };

            let build_for_callback = build.clone();
            let callback =
                wasm_bindgen::closure::Closure::<dyn FnMut(js_sys::Array, web_sys::IntersectionObserver)>::new(
                    move |entries: js_sys::Array, obs: web_sys::IntersectionObserver| {
                        let hit = entries.iter().any(|entry| {
                            entry
                                .dyn_ref::<web_sys::IntersectionObserverEntry>()
                                .map(|e| e.is_intersecting())
                                .unwrap_or(false)
                        });
                        if hit {
                            obs.disconnect();
                            build_for_callback();
                        }
                    },
                );
            // `into_js_value` moves ownership of the closure into a JsValue, so
            // it stays alive exactly as long as that value does, and a JsValue is
            // Send + Sync — which `on_cleanup` requires and a raw Closure is not.
            let callback = callback.into_js_value();
            let observer = match web_sys::IntersectionObserver::new_with_options(
                callback.unchecked_ref(),
                &web_sys::IntersectionObserverInit::new().root_margin("300px"),
            ) {
                Ok(o) => o,
                Err(_) => {
                    // No IntersectionObserver: build straight away rather than
                    // leave a block with no editor.
                    build();
                    return;
                }
            };
            let _ = observer.observe(el);
            on_cleanup(move || {
                observer.disconnect();
                drop(callback);
            });
        });
    }

    // JS -> Rust events.
    let my_id = id.clone();
    let handle = window_event_listener_untyped("cm", move |ev| {
        let Ok(custom) = ev.dyn_into::<web_sys::CustomEvent>() else {
            return;
        };
        let Some(json) = custom.detail().as_string() else {
            return;
        };
        let event = match serde_json::from_str::<CmEvent>(&json) {
            Ok(e) => e,
            Err(err) => {
                leptos::logging::error!("bad cm event: {err} in {json}");
                return;
            }
        };
        if event.id() != my_id {
            return;
        }
        match event {
            CmEvent::Changes { changes, head, .. } => on_edit.run(Edit { changes, head }),
            CmEvent::LinkClick { command, rest, .. } => {
                if let Some(cb) = on_link_click {
                    cb.run((command, rest));
                }
            }
            CmEvent::Selection { head, .. } => {
                if let Some(cb) = on_caret_moved {
                    cb.run(head);
                }
            }
        }
    });

    on_cleanup(move || {
        handle.remove();
        js_destroy(&id);
    });

    view! { <div node_ref=host_ref></div> }
}

// ---- page input capture (inert until `set_input_capture_enabled(true)`) ----
// Registered once at app start by main_for_turning_raw_browser_input_into_queued_page_input.rs.
// The executor's decisions all land here; nothing outside the executor may call cm::set_text,
// cm::set_selection, cm::focus or cm::focus_keep_caret once the executor is live.
// cm.rs stays the only file that sees JSON.

#[wasm_bindgen]
extern "C" {
    #[wasm_bindgen(js_namespace = cmBridge, js_name = setInputCaptureEnabled)]
    fn js_set_input_capture_enabled(enabled: bool);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = getSnapshot)]
    fn js_get_snapshot(id: &str) -> js_sys::Array;

    #[wasm_bindgen(js_namespace = cmBridge, js_name = insertTextAtSelection)]
    fn js_insert_text_at_selection(id: &str, text: &str);

    #[wasm_bindgen(js_namespace = cmBridge, js_name = replayKeyToCm)]
    fn js_replay_key_to_cm(
        id: &str,
        key: &str,
        shift: bool,
        ctrl: bool,
        alt: bool,
        meta: bool,
    ) -> bool;

    #[wasm_bindgen(js_namespace = cmBridge, js_name = completionOpen)]
    fn js_completion_open(id: &str) -> bool;

    #[wasm_bindgen(js_namespace = cmBridge, js_name = hasFocus)]
    fn js_has_focus(id: &str) -> bool;
}

/// Turn the window capture phase on or off. Called once, from the builder.
pub fn set_input_capture_enabled(enabled: bool) {
    js_set_input_capture_enabled(enabled);
}

/// (anchor, head, doc_len, ranges) in one bridge call. UTF-16 offsets.
pub fn get_snapshot(id: &str) -> (usize, usize, usize, usize) {
    let a = js_get_snapshot(id);
    let n = |i| a.get(i).as_f64().unwrap_or(0.0) as usize;
    (n(0), n(1), n(2), n(3))
}

/// Insert `text` at the current selection as if typed: the "changes" event fires.
pub fn insert_text_at_selection(id: &str, text: &str) {
    js_insert_text_at_selection(id, text);
}

/// Run CodeMirror's own key handlers for this key. true = something handled it.
pub fn replay_key_to_cm(
    id: &str,
    key: &str,
    shift: bool,
    ctrl: bool,
    alt: bool,
    meta: bool,
) -> bool {
    js_replay_key_to_cm(id, key, shift, ctrl, alt, meta)
}

/// True while the autocomplete popup is active in this editor.
pub fn completion_open(id: &str) -> bool {
    js_completion_open(id)
}

/// True while this editor has focus.
pub fn has_focus(id: &str) -> bool {
    js_has_focus(id)
}

/// One piece of raw browser input, parsed from the "cm_input" CustomEvent.
#[derive(Clone, Debug, Deserialize)]
#[serde(tag = "kind", rename_all = "snake_case")]
pub enum RawInput {
    TypedText {
        #[serde(rename = "id")]
        editor_id: String,
        text: String,
    },
    KeyPress {
        #[serde(rename = "id")]
        editor_id: String,
        key: String,
        shift: bool,
        ctrl: bool,
        alt: bool,
        meta: bool,
    },
    PointerDown {
        #[serde(rename = "id")]
        editor_id: String,
    },
    /// The editor committed text on its own (IME composition, a soft
    /// keyboard's word commit). The text is already in the editor by the time
    /// this fires; the item is a report, not a command. The executor sets the
    /// app's copy from it instead of inserting anything.
    EditorReportedText {
        #[serde(rename = "id")]
        editor_id: String,
        text: String,
        caret: usize,
    },
}

/// Register the app-lifetime listener for "cm_input". Call once at app start.
/// The closure is leaked on purpose: it must outlive every caller scope.
pub fn install_cm_input_listener(on_input: Callback<RawInput>) {
    let handle = window_event_listener_untyped("cm_input", move |ev| {
        let Ok(custom) = ev.dyn_into::<web_sys::CustomEvent>() else {
            return;
        };
        let Some(json) = custom.detail().as_string() else {
            return;
        };
        match serde_json::from_str::<RawInput>(&json) {
            Ok(raw) => on_input.run(raw),
            Err(err) => leptos::logging::error!("bad cm_input event: {err} in {json}"),
        }
    });
    std::mem::forget(handle);
}
