//! "New Page" dialog for the web interface's menu page.
//!
//! Mirrors the android app's `MainPages/NewPagePopup.kt`: a scrim, a panel with a
//! title field that starts focused, Cancel and Create. Create calls
//! `db::ui_ops::create_new_page` (which does the whole db write through the
//! batcher and pushes the unsent letters), and on success navigates into the page
//! it just made.
//!
//! Not built on `small_components/popup.rs`: that stack is toasts plus a
//! read-only message modal, and cannot take text input. It is still the place a
//! create failure is reported, through `show_error`.
//!
//! Enter submits, Escape and a scrim click close. Neither close works while a
//! create is in flight, and neither the Create button nor Enter can fire a second
//! create: the same `submitting` guard Android's popup has.
use leptos::ev;
use leptos::html;
use leptos::prelude::*;
use leptos::task::spawn_local;
use leptos_router::hooks::use_navigate;
use std::time::Duration;
use wasm_bindgen::JsCast;

use crate::db::ui_ops::create_new_page;
use crate::leptos_components::small_components::popup::show_error;

const CSS: &str = r#"
.npp-overlay { position: fixed; inset: 0; z-index: 100; background: rgba(10, 14, 24, 0.6); display: flex; align-items: flex-start; justify-content: center; padding: 80px 24px 24px; box-sizing: border-box; animation: npp-fade-in 160ms ease both; font-family: 'SF Mono', 'JetBrains Mono', 'Fira Code', Consolas, monospace; }
@keyframes npp-fade-in { from { opacity: 0; } to { opacity: 1; } }
.npp-panel { width: min(480px, 92vw); display: flex; flex-direction: column; gap: 14px; background: #1c2433; border: 1px solid #2c303a; border-radius: 14px; padding: 20px; color: #d8dce3; box-shadow: 0 24px 48px -18px rgba(0, 0, 0, 0.75); animation: npp-rise 180ms cubic-bezier(0.22, 1, 0.36, 1) both; }
@keyframes npp-rise { from { opacity: 0; transform: translateY(10px) scale(0.97); } to { opacity: 1; transform: none; } }
.npp-label { font-size: 12px; font-weight: 600; letter-spacing: 1px; text-transform: uppercase; color: #555a63; }
.npp-input { box-sizing: border-box; width: 100%; background: #161a21; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 15px; padding: 9px 10px; outline: none; }
.npp-input:focus { border-color: #5fd0b8; }
.npp-input::placeholder { color: #555a63; }
.npp-row { display: flex; justify-content: flex-end; gap: 8px; }
.npp-btn { background: transparent; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 13px; padding: 6px 12px; cursor: pointer; }
.npp-btn:hover:not(:disabled) { border-color: #5fd0b8; color: #5fd0b8; }
.npp-btn:disabled { opacity: 0.45; cursor: default; }
.npp-btn-accent { border-color: #5fd0b8; color: #5fd0b8; }
.npp-btn-accent:hover:not(:disabled) { background: #5fd0b8; color: #12151b; }
"#;

#[component]
pub fn NewPagePopup(on_dismiss: Callback<()>) -> impl IntoView {
    let navigate = use_navigate();
    let title = RwSignal::new(String::new());
    let submitting = RwSignal::new(false);
    let input_ref = NodeRef::<html::Input>::new();

    let can_create = move || !submitting.get() && !title.get().trim().is_empty();

    // Closing is refused while a create is in flight: the page may already exist
    // by the time the user changes their mind, and the navigation is coming.
    let close = Callback::new(move |_: ()| {
        if submitting.get_untracked() {
            return;
        }
        on_dismiss.run(());
    });

    let submit = Callback::new(move |_: ()| {
        if submitting.get_untracked() {
            return;
        }
        let trimmed = title.get_untracked().trim().to_string();
        if trimmed.is_empty() {
            return;
        }
        submitting.set(true);
        let navigate = navigate.clone();
        spawn_local(async move {
            match create_new_page(trimmed, true).await {
                Ok(page_id) => {
                    // Dismiss directly rather than through `close`: `submitting`
                    // is still set and the guard would refuse it.
                    on_dismiss.run(());
                    navigate(&format!("/MainContent/{page_id}"), Default::default());
                }
                Err(e) => {
                    leptos::logging::error!("create_new_page failed: {:?}", e);
                    // Keep the dialog and the typed title; let them retry.
                    submitting.set(false);
                    show_error(format!("could not create the page: {e:?}"));
                }
            }
        });
    });

    Effect::new(move |_| {
        set_timeout(
            move || {
                if let Some(el) = input_ref.get() {
                    if let Err(e) = el.focus() {
                        leptos::logging::error!("new_page_popup: focusing the title field: {e:?}");
                    }
                }
            },
            Duration::from_millis(0),
        );
    });

    Effect::new(move |_| {
        let handle = window_event_listener(ev::keydown, move |e: ev::KeyboardEvent| {
            if e.key() == "Escape" {
                close.run(());
            }
        });
        on_cleanup(move || handle.remove());
    });

    let on_overlay_click = move |ev: ev::MouseEvent| {
        let Some(target) = ev.target() else {
            return;
        };
        match target.dyn_into::<web_sys::Element>() {
            Ok(el) => {
                if el.class_list().contains("npp-overlay") {
                    close.run(());
                }
            }
            Err(_) => leptos::logging::error!(
                "new_page_popup: scrim click target is not an Element, so the click was ignored"
            ),
        }
    };

    view! {
        <style>{CSS}</style>
        <div class="npp-overlay" on:click=on_overlay_click>
            <div class="npp-panel" role="dialog" aria-modal="true" aria-labelledby="npp-heading">
                <div class="npp-label" id="npp-heading">"New Page"</div>
                <input
                    node_ref=input_ref
                    class="npp-input"
                    type="text"
                    placeholder="Type a title"
                    prop:value=move || title.get()
                    on:input=move |ev| title.set(event_target_value(&ev))
                    on:keydown=move |ev: ev::KeyboardEvent| {
                        if ev.key() == "Enter" {
                            submit.run(());
                        }
                    }
                />
                <div class="npp-row">
                    <button class="npp-btn" on:click=move |_| close.run(())>"Cancel"</button>
                    <button
                        class="npp-btn npp-btn-accent"
                        disabled=move || !can_create()
                        on:click=move |_| submit.run(())
                    >
                        "Create"
                    </button>
                </div>
            </div>
        </div>
    }
}
