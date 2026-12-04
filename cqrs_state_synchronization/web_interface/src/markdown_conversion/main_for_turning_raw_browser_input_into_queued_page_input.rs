//! The builder: turns raw browser input into queued page input.
//!
//! Called once at app start, right after main has stored the page input queue's
//! caller handle. It registers the app-lifetime "cm_input" listener (parsing is
//! cm.rs's job; this file only forwards) and then turns window capture on, so
//! from that moment every whitelisted key and every printable character inside a
//! registered editor arrives here as a RawInput instead of going straight into
//! CodeMirror.
//!
//! The listener never consults the editor registry. Items carry the physical
//! editor id they happened in; resolving that to a block and a mounted editor is
//! the executor's job. That keeps capture cheap — it runs on the browser's event
//! dispatch path — and keeps "input arrived before its target was ready" a
//! problem the executor solves rather than one capture has to avoid.
//!
//! The closure is intentionally leaked: it lives for the app, and there is no
//! scope that outlives it to tie it to.

use leptos::prelude::*;

use crate::complex_state::page_input_queue::page_input_queue_main::plexget_page_input_queue_caller_handle;
use crate::complex_state::page_input_queue::queued_input::KeyModifiers;
use crate::markdown_conversion::cm::{self, RawInput};

pub fn main_for_turning_raw_browser_input_into_queued_page_input() {
    let Some(caller_handle) = plexget_page_input_queue_caller_handle() else {
        leptos::logging::error!(
            "err_msg=page input queue caller handle is not set, \
             method=main_for_turning_raw_browser_input_into_queued_page_input, \
             file=markdown_conversion/main_for_turning_raw_browser_input_into_queued_page_input.rs"
        );
        return;
    };
    let caller_handle = caller_handle.clone();

    let on_input = Callback::new(move |raw: RawInput| match raw {
        RawInput::TypedText { editor_id, text } => {
            caller_handle.push_typed_text(editor_id, text);
        }
        RawInput::KeyPress {
            editor_id,
            key,
            shift,
            ctrl,
            alt,
            meta,
        } => {
            caller_handle.push_key_press(
                editor_id,
                key,
                KeyModifiers {
                    shift,
                    ctrl,
                    alt,
                    meta,
                },
            );
        }
        RawInput::PointerDown { editor_id } => {
            caller_handle.push_user_pointed_at_editor(editor_id);
        }
        RawInput::EditorReportedText {
            editor_id,
            text,
            caret,
        } => {
            caller_handle.push_editor_reported_text(editor_id, text, caret);
        }
    });

    cm::install_cm_input_listener(on_input);
    cm::set_input_capture_enabled(true);
}
