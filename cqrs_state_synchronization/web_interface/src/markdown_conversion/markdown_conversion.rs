//! `<MarkdownConversion />`: blackbox markdown editor for ONE block. Props mirror the app's
//! `MyBlockContent` so it can replace the `<textarea>`.
//!
//! Boundary:
//! - CodeMirror holds the text. `content` is a MIRROR of it: `on_edit` writes the editor's
//!   text into `content` and then tells the app, and the app's row signal flows back down
//!   through the drag container into the same `content` signal. A content change that equals
//!   `shared_last_text_reported_by_editor` is our own echo and does nothing.
//! - The only way Rust text enters the editor is the one-way reconcile rule, applied by the
//!   page input executor (`page_input_executor/`). This component only *asks* for a reconcile,
//!   through the page input queue's caller handle, whenever `content` changes to something the
//!   editor did not report. The old "push content into the editor whenever they differ"
//!   behaviour is gone: that push racing the user's typing was the fast-typing bug.
//! - Every callback carries the block id, so the app needs no adapter.
//! - Key intents (arrows, Enter, Backspace, Delete) are decided in Rust (`keys.rs`). While
//!   window capture is off they arrive as typed callbacks from `CmEditor`; once it is on, the
//!   executor replays them and this path is not used. JSON never leaves `cm.rs`.
//! - No caret logic lives here. `complex_state::focus::at_*` pushes a caret destination through
//!   the page input queue and the executor places it.
//! - Once `ready`, this component registers an `EditorHandle` so the executor can reach this
//!   editor without going through the component.
//! - Cursor positions and offsets are UTF-16 code units.
use std::collections::HashMap;
use std::sync::atomic::{AtomicBool, AtomicUsize, Ordering};
use std::sync::{Arc, Mutex};

use leptos::prelude::*;

use crate::complex_state::BlockInputEvent;
use crate::complex_state::page_input_queue::editor_handle::EditorHandle;
use crate::complex_state::page_input_queue::editor_handles_registry::{
    EditorHandleToken, plexset_register_editor_handle,
    plexset_unregister_editor_handle_if_still_mine,
};
use crate::complex_state::page_input_queue::page_input_queue_main::plexget_page_input_queue_caller_handle;
use crate::markdown_conversion::cm::{self, CmEditor, Edit, MarkerOverlay, PageTitle};
use crate::db::reads_wrapper::search::get_titles_for_page_ids;
use crate::markdown_conversion::edit::apply_changes;
use crate::markdown_conversion::main_for_on_link_click::page_nav::page_ids_in_text;
use crate::markdown_conversion::keys::Intent;

static NEXT_EDITOR_ID: AtomicUsize = AtomicUsize::new(1);

#[component]
pub fn MarkdownConversion(
    #[prop(into)] block_id: String,
    content: ArcRwSignal<String>,
    on_input: Callback<BlockInputEvent>,
    on_delete_request: Callback<String>,
    on_merge_with_above: Callback<(String, String)>,
    on_split: Callback<(String, String, String)>,
    on_navigate: Callback<(String, bool)>,
    #[prop(optional)] is_title: bool,
    #[prop(optional, into)] ghost: Option<Signal<bool>>,
    #[prop(optional, into)] placeholder: Option<String>,
    #[prop(optional)] on_link_click: Option<Callback<(String, String)>>,
    /// Fires with the UTF-16 caret offset whenever the caret moves while this editor has focus.
    #[prop(optional)]
    on_caret_moved: Option<Callback<usize>>,
    /// What to draw for the two text markers: this block's badges, and the part
    /// of the marker selection that falls inside this block. The editor draws
    /// it; where a marker is, is decided elsewhere.
    #[prop(optional)]
    marker_overlay: Option<Signal<MarkerOverlay>>,
    #[prop(optional, into)] class: Option<String>,
) -> impl IntoView {
    let editor_id = format!(
        "markdown-editor-{}",
        NEXT_EDITOR_ID.fetch_add(1, Ordering::Relaxed)
    );
    // Flips to true once the editor exists. Effects below wait on it.
    let ready = RwSignal::new(false);

    // Shared with the EditorHandle. The executor never sees MarkdownConversion.
    let shared_last_text_reported_by_editor: Arc<Mutex<String>> =
        Arc::new(Mutex::new(content.get_untracked()));
    let shared_was_enter_flag: Arc<AtomicBool> = Arc::new(AtomicBool::new(false));

    // The one place a structural Intent runs its four callbacks. The
    // EditorHandle wraps it for the executor's run_intent.
    //
    // EnterWithoutSplit is NOT handled here. It is not a structural intent: the
    // executor sets shared_was_enter_flag on the handle and replays Enter. That
    // keeps this closure free of any reactive handle, so calling it after the
    // block unmounts cannot touch a disposed value.
    let dispatch_intent: Arc<dyn Fn(Intent) + Send + Sync> = {
        let block_id = block_id.clone();
        let content = content.clone();
        Arc::new(move |intent: Intent| match intent {
            Intent::NavUp => on_navigate.run((block_id.clone(), false)),
            Intent::NavDown => on_navigate.run((block_id.clone(), true)),
            Intent::Split { before, after } if !is_title => {
                on_split.run((block_id.clone(), before, after))
            }
            Intent::MergeUp if !is_title => {
                let text = content.get_untracked();
                if text.is_empty() {
                    on_delete_request.run(block_id.clone());
                } else {
                    on_merge_with_above.run((block_id.clone(), text));
                }
            }
            _ => {}
        })
    };

    // User typed: apply the changes to `content` (pure Rust), tell the app (old -> new).
    let on_edit = {
        let content = content.clone();
        let block_id = block_id.clone();
        let editor_id = editor_id.clone();
        let shared_last_text = shared_last_text_reported_by_editor.clone();
        let shared_was_enter = shared_was_enter_flag.clone();
        Callback::new(move |edit: Edit| {
            // Set by the executor around a replayed Enter on a block whose
            // content was empty or whitespace-only.
            let was_enter_val = shared_was_enter.swap(false, Ordering::Relaxed);
            let old = content.get_untracked();
            let mut new = apply_changes(&old, &edit.changes);
            // Canary: the editor is the truth for what the user typed. A log here
            // means Rust and the editor disagreed while typing, which is exactly
            // the bug the page input queue is built to make impossible.
            let editor_text = cm::get_text(&editor_id);
            if editor_text != new {
                leptos::logging::error!(
                    "markdown_conversion: rust text != editor text, using editor text. rust={new:?} editor={editor_text:?}"
                );
                new = editor_text;
            }
            if new == old {
                return;
            }
            // Written BEFORE content.set, so the reconcile trigger reads this
            // change as our own echo (content == last reported => do nothing).
            // The lock is dropped before content.set runs, because a subscriber
            // of content is allowed to make cm:: calls.
            match shared_last_text.lock() {
                Ok(mut g) => *g = new.clone(),
                Err(e) => leptos::logging::error!(
                    "err_msg=shared_last_text_reported_by_editor lock poisoned: {e}, \
                     method=on_edit, file=markdown_conversion/markdown_conversion.rs"
                ),
            }
            content.set(new.clone());
            on_input.run(BlockInputEvent {
                block_id: block_id.clone(),
                old_text: old,
                new_text: new,
                was_enter: was_enter_val,
                cursor_pos: edit.head,
            });
        })
    };

    let link_cb = Callback::new(move |(command, rest): (String, String)| {
        if let Some(cb) = on_link_click {
            cb.run((command, rest));
        }
    });
    let caret_cb = Callback::new(move |pos: usize| {
        if let Some(cb) = on_caret_moved {
            cb.run(pos);
        }
    });
    let ready_cb = Callback::new(move |_: ()| ready.set(true));

    // content changed from outside (remote merge, split, merge, link insert) ->
    // ask the executor to reconcile. A change that equals the last text the
    // editor reported is our own echo and does nothing. The push itself is the
    // reconcile rule's job; this Effect never calls cm::set_text.
    {
        let content = content.clone();
        let block_id = block_id.clone();
        let shared_last_text = shared_last_text_reported_by_editor.clone();
        Effect::new(move |_| {
            let new_text = content.get();
            if !ready.get() {
                return;
            }
            let last_reported = match shared_last_text.lock() {
                Ok(g) => g.clone(),
                Err(e) => {
                    leptos::logging::error!(
                        "err_msg=shared_last_text_reported_by_editor lock poisoned: {e}, \
                         method=reconcile_trigger_effect, \
                         file=markdown_conversion/markdown_conversion.rs"
                    );
                    return;
                }
            };
            if new_text == last_reported {
                return;
            }
            match plexget_page_input_queue_caller_handle() {
                Some(caller) => caller.push_reconcile_block_with_content(block_id.clone(), 0),
                None => leptos::logging::error!(
                    "err_msg=page input queue is not initialized, \
                     method=reconcile_trigger_effect, \
                     file=markdown_conversion/markdown_conversion.rs"
                ),
            }
        });
    }

    // Label `[[PageNav|id]]` links with the page's title, visually only. Fires when the editor
    // is ready (onload) and whenever content changes (a link was inserted). Only ids this
    // block hasn't looked up yet cause a db read.
    {
        let content = content.clone();
        let id = editor_id.clone();
        let known: Arc<Mutex<HashMap<String, PageTitle>>> = Arc::new(Mutex::new(HashMap::new()));
        Effect::new(move |_| {
            let text = content.get();
            if !ready.get() {
                return;
            }
            let missing: Vec<String> = match known.lock() {
                Ok(g) => page_ids_in_text(&text)
                    .into_iter()
                    .filter(|page_id| !g.contains_key(page_id))
                    .collect(),
                Err(_) => return,
            };
            if missing.is_empty() {
                return;
            }
            let known = known.clone();
            let id = id.clone();
            leptos::reactive::spawn_local(async move {
                match get_titles_for_page_ids(missing).await {
                    Ok(found) => {
                        if found.is_empty() {
                            return;
                        }
                        let snapshot = match known.lock() {
                            Ok(mut g) => {
                                for (page_id, title) in found {
                                    g.insert(
                                        page_id,
                                        PageTitle {
                                            title,
                                            disabled: false,
                                        },
                                    );
                                }
                                g.clone()
                            }
                            Err(_) => return,
                        };
                        cm::set_titles(&id, &snapshot);
                    }
                    Err(e) => leptos::logging::error!("link title lookup failed: {:?}", e),
                }
            });
        });
    }

    {
        // One rule, two reasons. A ghost block is a block being dragged away and
        // must not take input; an editing lock is set while an incoming letter is
        // being merged into the open page. Two separate Effects would each write
        // `set_editable` and the last one to run would win regardless of the
        // other, so the condition lives here in a single place.
        let id = editor_id.clone();
        let ghost_for_editability = ghost;
        Effect::new(move |_| {
            let is_ghost = ghost_for_editability.map(|g| g.get()).unwrap_or(false);
            let locked = crate::complex_state::editing_lock::plexget_editing_locked();
            if !ready.get() {
                return;
            }
            cm::set_editable(&id, !is_ghost && !locked);
        });
    }

    if let Some(text) = placeholder {
        let id = editor_id.clone();
        Effect::new(move |_| {
            if !ready.get() {
                return;
            }
            cm::set_placeholder(&id, &text);
        });
    }

    // Markers. Rust owns the positions, so this only pushes what the overlay
    // says; the editor never remaps a marker through a change of its own.
    //
    // The overlay is derived from the whole block list, which changes on every
    // keystroke, so the value is compared against the last one pushed: most
    // blocks carry no marker and no selection and would otherwise get an empty
    // push per character typed anywhere on the page.
    if let Some(overlay) = marker_overlay {
        let id = editor_id.clone();
        // The last overlay pushed, so a block with no markers doesn't get an
        // empty push for every character typed anywhere on the page. A signal
        // rather than a captured local: the effect closure has to stay `Fn`,
        // and assigning to a captured local would make it `FnMut`.
        let last_pushed: RwSignal<Option<MarkerOverlay>> = RwSignal::new(None);
        Effect::new(move |_| {
            if !ready.get() {
                return;
            }
            let current = overlay.get();
            if last_pushed.get_untracked().as_ref() == Some(&current) {
                return;
            }
            cm::set_markers(&id, &current);
            last_pushed.set(Some(current));
        });
    }

    install_editor_handle_registration(
        block_id.clone(),
        editor_id.clone(),
        is_title,
        content.clone(),
        shared_last_text_reported_by_editor,
        shared_was_enter_flag,
        dispatch_intent,
        ready,
    );

    let initial = content.get_untracked();
    let container_class = class.unwrap_or_else(|| "markdown-conversion-box".to_string());

    view! {
        <div class=container_class data-markdown-editor-id=editor_id.clone()>
            <CmEditor
                id=editor_id.clone()
                initial=initial
                on_edit=on_edit
                on_link_click=link_cb
                on_ready=ready_cb
                on_caret_moved=caret_cb
            />
        </div>
    }
}

/// Registers this block's `EditorHandle` once the editor is ready; unregisters on cleanup, but
/// only if the registry entry is still this mount's own.
#[allow(clippy::too_many_arguments)]
fn install_editor_handle_registration(
    block_id: String,
    editor_id: String,
    is_title: bool,
    content: ArcRwSignal<String>,
    shared_last_text_reported_by_editor: Arc<Mutex<String>>,
    shared_was_enter_flag: Arc<AtomicBool>,
    run_intent: Arc<dyn Fn(Intent) + Send + Sync>,
    ready: RwSignal<bool>,
) {
    let my_token: Arc<Mutex<Option<EditorHandleToken>>> = Arc::new(Mutex::new(None));

    {
        let block_id = block_id.clone();
        let my_token = my_token.clone();
        Effect::new(move |_| {
            if !ready.get() {
                return;
            }
            let handle = Arc::new(EditorHandle::new(
                editor_id.clone(),
                block_id.clone(),
                is_title,
                content.clone(),
                shared_last_text_reported_by_editor.clone(),
                shared_was_enter_flag.clone(),
                run_intent.clone(),
            ));
            let token = plexset_register_editor_handle(block_id.clone(), handle);
            match my_token.lock() {
                Ok(mut g) => *g = Some(token),
                Err(e) => leptos::logging::error!(
                    "err_msg=editor handle token lock poisoned: {e}, \
                     method=install_editor_handle_registration, \
                     file=markdown_conversion/markdown_conversion.rs"
                ),
            }
        });
    }

    on_cleanup(move || {
        let token = match my_token.lock() {
            Ok(mut g) => g.take(),
            Err(e) => {
                leptos::logging::error!(
                    "err_msg=editor handle token lock poisoned: {e}, \
                     method=install_editor_handle_registration cleanup, \
                     file=markdown_conversion/markdown_conversion.rs"
                );
                None
            }
        };
        if let Some(token) = token {
            plexset_unregister_editor_handle_if_still_mine(&block_id, token);
        }
    });
}
