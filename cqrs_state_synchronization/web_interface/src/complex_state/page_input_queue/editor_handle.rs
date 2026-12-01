//! `EditorHandle` is how the executor talks to ONE editor.
//!
//! It holds the editor id and the block id, whether the block is the title,
//! the content signal (the mirror of the editor's text), the shared last
//! reported text (the reconcile rule's "did we push this?" mark), the enter
//! flag, and the closure that runs a structural Intent through
//! MarkdownConversion's four structural callbacks.
//!
//! After the page input queue lands, no code outside `page_input_executor/`
//! and this file may call cm::set_text, cm::set_selection, cm::focus or
//! cm::focus_keep_caret. Every cm:: call the executor makes goes through the
//! methods on this handle.
//!
//! Touchers:
//! - `complex_state/page_input_queue/editor_handles_registry.rs` (register,
//!   unregister, lookup, wait). Built by
//!   `markdown_conversion/markdown_conversion.rs` once the editor is ready;
//!   the handle is Arc-shared into the registry.
//! - `page_input_executor/*` (the executor). It obtains a handle from the
//!   registry and calls the methods below.

use std::sync::atomic::{AtomicBool, Ordering};
use std::sync::{Arc, Mutex};

use leptos::prelude::*;

use crate::markdown_conversion::cm;
use crate::markdown_conversion::keys::Intent;

pub struct EditorHandle {
    pub editor_id: String,
    pub block_id: String,
    pub is_title: bool,

    /// The mirror of the editor's text. The executor never reads from this for
    /// input decisions; it's the signal the app sees.
    pub content: ArcRwSignal<String>,

    /// The text the editor last reported through a "changes" event. `on_edit`
    /// writes this BEFORE writing `content`, so a content change that came from
    /// the editor reads as an echo, not as "someone outside changed it".
    pub shared_last_text_reported_by_editor: Arc<Mutex<String>>,

    /// Enter-was-pressed flag, set by the executor around a replayed Enter on a
    /// block whose content was empty or whitespace-only.
    pub shared_was_enter_flag: Arc<AtomicBool>,

    run_intent: Arc<dyn Fn(Intent) + Send + Sync>,
}

impl EditorHandle {
    #[allow(clippy::too_many_arguments)]
    pub fn new(
        editor_id: String,
        block_id: String,
        is_title: bool,
        content: ArcRwSignal<String>,
        shared_last_text_reported_by_editor: Arc<Mutex<String>>,
        shared_was_enter_flag: Arc<AtomicBool>,
        run_intent: Arc<dyn Fn(Intent) + Send + Sync>,
    ) -> Self {
        Self {
            editor_id,
            block_id,
            is_title,
            content,
            shared_last_text_reported_by_editor,
            shared_was_enter_flag,
            run_intent,
        }
    }

    /// (anchor, head, doc_len, ranges) in one bridge call. UTF-16 code units.
    pub fn snapshot(&self) -> (usize, usize, usize, usize) {
        cm::get_snapshot(&self.editor_id)
    }

    /// Current editor text, straight from CodeMirror.
    pub fn current_text(&self) -> String {
        cm::get_text(&self.editor_id)
    }

    /// Insert `text` at the selection as user typing: a "changes" event fires.
    pub fn insert_text_at_selection(&self, text: &str) {
        cm::insert_text_at_selection(&self.editor_id, text);
    }

    /// Run CodeMirror's own key handlers for this key. true = something handled it.
    pub fn replay_key(&self, key: &str, shift: bool, ctrl: bool, alt: bool, meta: bool) -> bool {
        cm::replay_key_to_cm(&self.editor_id, key, shift, ctrl, alt, meta)
    }

    /// Replace the document with a minimal diff, caret kept, no echo.
    pub fn set_text(&self, text: &str) {
        cm::set_text(&self.editor_id, text);
    }

    pub fn set_selection(&self, anchor: usize, head: usize) {
        cm::set_selection(&self.editor_id, anchor, head);
    }

    pub fn focus_keep_caret(&self) {
        cm::focus_keep_caret(&self.editor_id);
    }

    pub fn has_focus(&self) -> bool {
        cm::has_focus(&self.editor_id)
    }

    pub fn completion_open(&self) -> bool {
        cm::completion_open(&self.editor_id)
    }

    pub fn last_text_reported_by_editor(&self) -> Result<String, String> {
        self.shared_last_text_reported_by_editor
            .lock()
            .map(|g| g.clone())
            .map_err(|e| {
                format!(
                    "err_msg=shared_last_text_reported_by_editor lock poisoned: {e}, \
                     method=last_text_reported_by_editor, \
                     file=complex_state/page_input_queue/editor_handle.rs"
                )
            })
    }

    pub fn set_last_text_reported_by_editor(&self, text: String) -> Result<(), String> {
        match self.shared_last_text_reported_by_editor.lock() {
            Ok(mut g) => {
                *g = text;
                Ok(())
            }
            Err(e) => Err(format!(
                "err_msg=shared_last_text_reported_by_editor lock poisoned: {e}, \
                 method=set_last_text_reported_by_editor, \
                 file=complex_state/page_input_queue/editor_handle.rs"
            )),
        }
    }

    pub fn was_enter(&self) -> bool {
        self.shared_was_enter_flag.load(Ordering::Relaxed)
    }

    pub fn set_was_enter(&self, value: bool) {
        self.shared_was_enter_flag.store(value, Ordering::Relaxed);
    }

    /// Run a structural Intent through MarkdownConversion's four callbacks.
    pub fn run_intent(&self, intent: Intent) {
        (self.run_intent)(intent);
    }
}
