use leptos::prelude::*;

const PEN_IMG: &str = r#"<svg width="20" height="20" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" xmlns="http://www.w3.org/2000/svg"><path d="M12 20h9"></path><path d="M16.5 3.5a2.121 2.121 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z"></path></svg>"#;

#[derive(Clone)]
pub struct EditMenu {
    pub title: Option<String>,
    pub page_id: Option<String>,
    pub visible: bool,
}

#[component]
pub fn EditTitleButton(
    edit_menu: RwSignal<EditMenu>,
    page_id: String,
    title: String,
) -> impl IntoView {
    view! {
        <button
            class="peek_button"
            inner_html=PEN_IMG
            on:click=move |_| {
                edit_menu.update(|em| {
                    em.page_id = Some(page_id.clone());
                    em.title = Some(title.clone());
                    em.visible = true;
                });
            }
        ></button>
    }
}
