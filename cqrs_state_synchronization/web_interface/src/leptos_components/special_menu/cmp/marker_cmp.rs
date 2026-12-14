use leptos::prelude::*;

use crate::leptos_components::special_menu::internally_shared::{MarkerMenuHandles, MenuOption};

// The "marker" entry in the special menu's keyword list. Row one is always
// there, so a marker can be placed without going into the marker menu. Row
// two appears once at least one marker exists: Clear, plus the way into the
// marker menu once both exist.
#[component]
pub fn MarkerWidget(ms: RwSignal<Option<MenuOption>>, handles: MarkerMenuHandles) -> impl IntoView {
    // Each reactive read needs its own copy of the signal so no two closures
    // steal one from each other.
    let has_marker1_for_any = handles.has_marker1.clone();
    let has_marker2_for_any = handles.has_marker2.clone();
    let has_marker1_for_both = handles.has_marker1.clone();
    let has_marker2_for_both = handles.has_marker2.clone();
    let clear_cb = handles.clear_markers;
    let place1 = handles.place_marker1;
    let place2 = handles.place_marker2;

    view! {
        <div id="marker_widget">
            <div class="marker_menu_row">
                <button on:click=move |_| place1.run(())>"Marker 1"</button>
                <button on:click=move |_| place2.run(())>"Marker 2"</button>
            </div>
            {move || {
                if !(has_marker1_for_any.get() || has_marker2_for_any.get()) {
                    return None;
                }
                let clear = clear_cb.clone();
                let both = has_marker1_for_both.get() && has_marker2_for_both.get();
                Some(view! {
                    <div class="marker_menu_row">
                        <button on:click=move |_| clear.run(())>"Clear"</button>
                        {both.then(|| view! {
                            <button on:click=move |_| ms.set(Some(MenuOption::MarkerMenu))>"Marker Menu"</button>
                        })}
                    </div>
                })
            }}
        </div>
    }
}

// The marker menu page itself, reached from the widget above. The three
// actions only do anything while both markers exist and the span between them
// is not empty, so they are disabled rather than hidden: a menu whose rows move
// around is worse than one with dead buttons.
#[component]
pub fn MarkerMenu(handles: MarkerMenuHandles) -> impl IntoView {
    let has_selection = handles.has_selection;
    let has_selection_for_group = handles.has_selection;
    let copy_cb = handles.copy_selection;
    let cut_cb = handles.cut_selection;
    let delete_cb = handles.delete_selection;
    let group_cb = handles.group_selection;

    view! {
        <div id="marker_menu">
            <div class="marker_menu_row">
                <button
                    disabled=move || !has_selection.get()
                    on:click=move |_| copy_cb.run(())
                >"Copy"</button>
                <button
                    disabled=move || !has_selection.get()
                    on:click=move |_| cut_cb.run(())
                >"Cut"</button>
                <button
                    disabled=move || !has_selection.get()
                    on:click=move |_| delete_cb.run(())
                >"Delete"</button>
                <button
                    disabled=move || !has_selection_for_group.get()
                    on:click=move |_| group_cb.run(())
                >"Group"</button>
            </div>
        </div>
    }
}