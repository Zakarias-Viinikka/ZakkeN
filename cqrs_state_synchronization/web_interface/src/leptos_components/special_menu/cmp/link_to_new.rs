use leptos::{html, prelude::*};

#[component]
pub fn LinkToNewPage(cb_finish: impl Fn(String) + Send + 'static + Clone) -> impl IntoView {
    let txt_field_signal = RwSignal::new("".to_string());
    //focus the field at load
    let txt_field: NodeRef<html::Input> = NodeRef::new();
    Effect::new(move |_| {
        if let Some(input) = txt_field.get() {
            if let Err(err) = input.focus() {
                leptos::logging::error!("Failed to focus input: {err:?}");
            }
        }
    });

    view!(
        <input
            node_ref=txt_field
            type="text"
            id="special_menu_text_field"
            on:input:target=move |ev| {
                txt_field_signal.set(ev.target().value());
            }
        />
        <button on:click=move |_| {
            cb_finish(txt_field_signal.get_untracked())
        }>
        "Create new page with title you typed in input above"
        </button>
    )
}
