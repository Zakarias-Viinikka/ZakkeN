use leptos::{html, prelude::*};
use leptos_meta::Stylesheet;

use crate::leptos_components::special_menu::{
    internally_shared::*, link_to_existing::LinkToExistingPageComp, link_to_new::LinkToNewPage,
    marker_cmp::{MarkerMenu, MarkerWidget},
};

const KEYWORD_PICKER: &[(&str, MenuOption)] = &[
    ("new page", MenuOption::MakeNewPageAndLinkToIt),
    ("link to existing page", MenuOption::LinkToExistingPage),
    ("marker", MenuOption::MarkerMenu),
    ("delete group", MenuOption::DeleteGroup),
];

// The one KEYWORD_PICKER entry that renders as its own widget in the list
// instead of a plain button, because it carries the marker buttons inline.
const MARKER_KEYWORD: &str = "marker";

#[component]
pub fn SpecialMenu(
    cb_finish_linking_to_existing_page: impl Fn(TitleMatch) + Send + 'static + Clone,
    cb_link_to_new_page: impl Fn(String) + Send + 'static + Clone,
    marker_menu: MarkerMenuHandles,
    delete_group_at_caret: Callback<()>,
) -> impl IntoView {
    let menu_state: RwSignal<Option<MenuOption>> = RwSignal::new(None);
    view!(
        <Stylesheet href="/css/special_menu.css"/>
        <div id="menu_container">
        {
            move || if let Some(mo) = menu_state.get() {
                match mo {
                    MenuOption::MakeNewPageAndLinkToIt => {
                        view!(<LinkToNewPage  cb_finish=cb_link_to_new_page.clone() />).into_any()
                    },
                    MenuOption::LinkToExistingPage => view!(
                        <LinkToExistingPageComp
                        cb_finish=cb_finish_linking_to_existing_page.clone()
                        />
                    ).into_any(),
                    MenuOption::MarkerMenu => view!(
                        <MarkerMenu handles=marker_menu.clone() />
                    ).into_any(),
                    MenuOption::DeleteGroup => view!(
                        <DeleteGroupButton delete_group_at_caret=delete_group_at_caret.clone() />
                    ).into_any(),
                }
            } else {
                view!(<WriteField ms=menu_state handles=marker_menu.clone() />).into_any()
            }
        }
        </div>
    )
}

#[component]
fn WriteField(ms: RwSignal<Option<MenuOption>>, handles: MarkerMenuHandles) -> impl IntoView {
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

    let keyword_matches = create_keyword_matcher(txt_field_signal);

    view!(
            <input
                node_ref=txt_field
                type="text"
                id="special_menu_text_field"
                on:input:target=move |ev| {
                    txt_field_signal.set(ev.target().value());
                }
            />

        //show all keyword matches
        <For
                each=move || keyword_matches.get()
                key=|keyword| *keyword
                children=move |item| {
                    // The marker entry carries its own buttons, so it does not
                    // behave like the other keyword rows.
                    if item == MARKER_KEYWORD {
                        return view!(<MarkerWidget ms=ms handles=handles.clone() />).into_any();
                    }
                    view! {
                        <button on:click=move |_| {
                            //get enum from matching string (item)
                            let e =KEYWORD_PICKER
                                .iter()
                                .find(|(key,_)| *key == item)
                                .unwrap()
                                .1
                                .clone();


                            ms.set(Some(e))
                        }>
                            {item}
                        </button><br/>
                    }.into_any()
                }
        />
    )
}

fn create_keyword_matcher(text_field: RwSignal<String>) -> RwSignal<Vec<&'static str>> {
    let keyword_matcher = RwSignal::new(vec![]);

    Effect::new(move |_| {
        keyword_matcher.set(vec![]);
        keyword_matcher.set(
            KEYWORD_PICKER
                .iter()
                .filter(|(key, _)| key.contains(text_field.get().to_lowercase().as_str()))
                .map(|(key, _)| *key)
                .collect(),
        );
    });
    keyword_matcher
}

#[component]
fn DeleteGroupButton(delete_group_at_caret: Callback<()>) -> impl IntoView {
    view! {
        <button on:click=move |_| delete_group_at_caret.run(())>"delete group"</button>
    }
}

//mod helpers {}
