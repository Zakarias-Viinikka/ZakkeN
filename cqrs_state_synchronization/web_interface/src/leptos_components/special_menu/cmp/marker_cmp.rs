use leptos::prelude::*;

use crate::leptos_components::special_menu::internally_shared::MarkerMenuHandles;

// The "marker" entry in the special menu's keyword list. It shows what can be
// done with the markers as they stand, so there is no second page to open:
//
// - no marker placed: Marker 1, Marker 2
// - one marker placed: the same, plus Clear
// - both placed: the same, plus Copy, Cut, Delete, Group
//
// The four selection actions are disabled rather than hidden while both
// markers sit in the same place: a menu whose rows move around is worse than
// one with dead buttons. Every button closes the menu once it is done; that
// happens in the callbacks the container hands in, not here.
#[component]
pub fn MarkerWidget(handles: MarkerMenuHandles) -> impl IntoView {
    let has_marker1 = handles.has_marker1;
    let has_marker2 = handles.has_marker2;
    let has_selection = handles.has_selection;
    let place1 = handles.place_marker1;
    let place2 = handles.place_marker2;
    let clear_cb = handles.clear_markers;
    let copy_cb = handles.copy_selection;
    let cut_cb = handles.cut_selection;
    let delete_cb = handles.delete_selection;
    let group_cb = handles.group_selection;

    view! {
        <div id="marker_widget">
            <div class="marker_menu_row">
                <button on:click=move |_| place1.run(())>"Marker 1"</button>
                <button on:click=move |_| place2.run(())>"Marker 2"</button>
            </div>
            {move || (has_marker1.get() || has_marker2.get()).then(|| view! {
                <div class="marker_menu_row">
                    <button on:click=move |_| clear_cb.run(())>"Clear"</button>
                </div>
            })}
            {move || (has_marker1.get() && has_marker2.get()).then(|| view! {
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
                        disabled=move || !has_selection.get()
                        on:click=move |_| group_cb.run(())
                    >"Group"</button>
                </div>
            })}
        </div>
    }
}