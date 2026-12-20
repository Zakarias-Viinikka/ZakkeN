//! The edit-page popup: title field, "Remove from menu" and "Delete page".
use leptos::prelude::*;

use crate::leptos_components::action_buttons::delete_page_button::DeletePageButton;
use crate::leptos_components::action_buttons::edit_title_button::EditMenu;
use crate::leptos_components::action_buttons::remove_from_menu_button::RemoveFromMenuButton;
use crate::leptos_components::action_buttons::title_input::TitleInput;

const CSS: &str = r#"
.etm-overlay { position: fixed; inset: 0; z-index: 100; background: rgba(10, 14, 24, 0.6); display: flex; align-items: flex-start; justify-content: center; padding: 80px 24px 24px; box-sizing: border-box; animation: etm-fade-in 160ms ease both; font-family: 'SF Mono', 'JetBrains Mono', 'Fira Code', Consolas, monospace; }
@keyframes etm-fade-in { from { opacity: 0; } to { opacity: 1; } }
.etm-panel { width: min(420px, 92vw); display: flex; flex-direction: column; gap: 14px; background: #1c2433; border: 1px solid #2c303a; border-radius: 14px; padding: 20px; color: #d8dce3; box-shadow: 0 24px 48px -18px rgba(0, 0, 0, 0.75); animation: etm-rise 180ms cubic-bezier(0.22, 1, 0.36, 1) both; }
@keyframes etm-rise { from { opacity: 0; transform: translateY(10px) scale(0.97); } to { opacity: 1; transform: none; } }
.etm-label { font-size: 12px; font-weight: 600; letter-spacing: 1px; text-transform: uppercase; color: #555a63; }
.etm-input { box-sizing: border-box; width: 100%; background: #161a21; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 15px; padding: 9px 10px; outline: none; }
.etm-input:focus { border-color: #5fd0b8; }
.etm-actions { display: flex; flex-direction: column; gap: 8px; }
.etm-btn { box-sizing: border-box; width: 100%; background: transparent; border: 1px solid #2c303a; border-radius: 6px; color: #d8dce3; font-family: inherit; font-size: 13px; padding: 9px 12px; cursor: pointer; text-align: center; }
.etm-btn:hover { border-color: #5fd0b8; color: #5fd0b8; }
.etm-btn-danger { border-color: #6b2f38; color: #e0736f; }
.etm-btn-danger:hover { background: #e0736f; border-color: #e0736f; color: #12151b; }
"#;

#[component]
pub fn EditTitleMenu(edit_menu: RwSignal<EditMenu>) -> impl IntoView {
    let dismiss = move || {
        edit_menu.update(|em| em.visible = false);
    };

    view! {
        <style>{CSS}</style>
        <div class="etm-overlay" on:click=move |_| dismiss()>
            // stop the panel's clicks from reaching the scrim
            <div class="etm-panel" role="dialog" aria-modal="true" aria-labelledby="etm-heading" on:click=move |ev| ev.stop_propagation()>
                <div class="etm-label" id="etm-heading">"Edit Page"</div>
                <TitleInput edit_menu=edit_menu />
                <div class="etm-actions">
                    <RemoveFromMenuButton edit_menu=edit_menu />
                    <DeletePageButton edit_menu=edit_menu />
                </div>
                <div class="etm-actions">
                    <button class="etm-btn" on:click=move |_| dismiss()>"Cancel"</button>
                </div>
            </div>
        </div>
    }
}
