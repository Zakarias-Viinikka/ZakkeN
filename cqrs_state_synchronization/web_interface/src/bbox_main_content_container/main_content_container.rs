use super::bbox_drag_reorder::{
    BlockRenderInput, DragReorderBlackBox, MoveEvent, MoveGroupEvent, PageInput,
};
use super::main_for_group_actions::{
    main_for_deleting_the_group_at_caret, main_for_grouping_the_marker_selection,
};
use super::main_for_inserting_link_to_existing_page::main_for_inserting_link_to_existing_page_at_position;
use super::main_for_marker_actions::{
    main_for_copying_selection, main_for_cutting_selection, main_for_deleting_selection,
};
use crate::complex_state::special_menu_is_open::{
    plexget_special_menu_is_open, plexget_special_menu_is_open_untracked,
    plexset_special_menu_is_open,
};
use crate::complex_state::{Block, BlockInputEvent, close_special_menu, focus};
use crate::leptos_components::small_components::popup::show_popup;
use crate::leptos_components::special_menu::core::SpecialMenu;
use crate::leptos_components::special_menu::internally_shared::{MarkerMenuHandles, TitleMatch};
use crate::page_state::OpenPages;
use leptos::ev::{KeyboardEvent, keydown};
use leptos::prelude::*;

use super::marker_state::{MarkerState, TextMarker, shift_markers_for_block};
use super::my_block_content::MyBlockContent;
use super::shared_internally::LastEditInfo;

#[component]
pub fn DragReorderContainer(
    #[prop(into)] pages: Signal<Vec<PageInput>>,
    #[prop(into)] blocks: Signal<Vec<Block>>,
    on_move: Callback<MoveEvent>,
    on_move_group: Callback<MoveGroupEvent>,
    on_block_input: Callback<BlockInputEvent>,
    on_delete_request: Callback<String>,
    on_merge_with_above: Callback<(String, String)>,
    on_split: Callback<(String, String, String)>,
    on_navigate: Callback<(String, bool)>,
) -> impl IntoView {
    let open = expect_context::<OpenPages>();
    // Written by every block (via MyBlockContent) when its caret moves. The editors only report
    // while focused, so it stays put while the menu's input has focus.
    // Default (empty block id) means nothing was touched yet.
    let last_edit = RwSignal::new(LastEditInfo::default());
    let marker1: RwSignal<Option<TextMarker>> = RwSignal::new(None);
    let marker2: RwSignal<Option<TextMarker>> = RwSignal::new(None);
    // Handed to every block's editor, and to the marker menu. `blocks` is the
    // same signal the drag box renders from, so the selection follows a drag.
    let marker_state = MarkerState {
        marker1,
        marker2,
        blocks,
    };

    // Whether the menu is open is global (complex_state/special_menu_is_open.rs)
    // so anything can close it. It must not outlive this container, though: a
    // menu left open when the container goes away would be open again on the
    // next mount.
    on_cleanup(close_special_menu);

    let render_block = Callback::new(move |block: BlockRenderInput| {
        let on_input = Callback::new(move |evt: BlockInputEvent| {
            // A marker is glued to its spot in the text, so it has to move
            // before anyone downstream reads the new text and the old marker.
            shift_markers_for_block(marker_state, &evt);
            on_block_input.run(evt);
        });
        let on_del = Callback::new(move |bid: String| {
            on_delete_request.run(bid);
        });
        let on_merge = Callback::new(move |(bid, text): (String, String)| {
            on_merge_with_above.run((bid, text));
        });
        let on_split_cb = Callback::new(move |args: (String, String, String)| {
            on_split.run(args);
        });
        view! {
            <MyBlockContent
                block=block
                on_input=on_input
                on_delete_request=on_del
                on_merge_with_above=on_merge
                on_split=on_split_cb
                on_navigate=on_navigate
                last_edit=last_edit
                marker_state=marker_state
            />
        }
        .into_any()
    });

    toggle_special_menu_when_user_presses_ctrl_e(last_edit);

    // The marker state lives here because `last_edit` does: placing a marker
    // means "put it where the caret was last reported". Every action closes the
    // menu once it is done. Placing a marker also puts the caret back, so the
    // user can move to the other end and open the menu again for the second
    // marker. Cut and Delete put the caret back themselves.
    let marker_menu_handles = MarkerMenuHandles {
        has_marker1: Signal::derive(move || marker1.get().is_some()),
        has_marker2: Signal::derive(move || marker2.get().is_some()),
        has_selection: Signal::derive(move || marker_state.has_selection()),
        place_marker1: Callback::new(move |_: ()| {
            let Some((block_id, position)) = marker_target(&last_edit, &blocks) else {
                return;
            };
            marker1.set(Some(TextMarker {
                block_id: block_id.clone(),
                position,
            }));
            close_special_menu();
            focus::at_pos(block_id, position);
        }),
        place_marker2: Callback::new(move |_: ()| {
            let Some((block_id, position)) = marker_target(&last_edit, &blocks) else {
                return;
            };
            marker2.set(Some(TextMarker {
                block_id: block_id.clone(),
                position,
            }));
            close_special_menu();
            focus::at_pos(block_id, position);
        }),
        clear_markers: Callback::new(move |_: ()| {
            marker1.set(None);
            marker2.set(None);
            close_special_menu();
            put_caret_back_where_it_was(last_edit);
        }),
        copy_selection: Callback::new(move |_: ()| {
            // The clipboard write has to start inside the click, so copy first, then close.
            main_for_copying_selection(marker_state);
            close_special_menu();
            put_caret_back_where_it_was(last_edit);
        }),
        cut_selection: Callback::new(move |_: ()| {
            main_for_cutting_selection(open, marker_state);
            close_special_menu();
        }),
        delete_selection: Callback::new(move |_: ()| {
            main_for_deleting_selection(open, marker_state);
            close_special_menu();
        }),
        group_selection: Callback::new(move |_: ()| {
            main_for_grouping_the_marker_selection(open, marker_state);
            close_special_menu();
        }),
    };

    view! {
        <DragReorderBlackBox
            pages=pages
            blocks=blocks
            on_move=on_move
            on_move_group=on_move_group
            render_block=render_block
        />
        {move || {
            let mm = marker_menu_handles.clone();
            plexget_special_menu_is_open().then(|| view! {
                <SpecialMenu
                    marker_menu=mm
                    delete_group_at_caret=Callback::new(move |_: ()| {
                        let at = last_edit.get_untracked();
                        close_special_menu();
                        main_for_deleting_the_group_at_caret(open, at);
                    })
                    use_template_at_caret=Callback::new(move |template_page_id: String| {
                        let at = last_edit.get_untracked();
                        close_special_menu();
                        // checked first so no unlinked page gets made
                        if at.block_id.is_empty() {
                            show_popup("Click into a block first, then use the template.");
                            return;
                        }
                        leptos::reactive::spawn_local(async move {
                            match crate::templates::main_for_making_a_page_from_a_template(template_page_id).await {
                                Ok(page_id) => main_for_inserting_link_to_existing_page_at_position(
                                    open,
                                    at.block_id,
                                    at.position_last_selected,
                                    page_id,
                                ),
                                Err(e) => show_popup(format!("could not use the template: {e:?}")),
                            }
                        });
                    })
                    cb_finish_linking_to_existing_page=move |picked: TitleMatch| {
                        let at = last_edit.get_untracked();
                        close_special_menu();
                        // shows a popup if the block is empty or gone, and puts the caret
                        // right after the link if it worked
                        main_for_inserting_link_to_existing_page_at_position(
                            open,
                            at.block_id,
                            at.position_last_selected,
                            picked.page_id,
                        );
                    }
                    cb_link_to_new_page=move |title: String| {
                        let at = last_edit.get_untracked();
                        close_special_menu();
                        leptos::reactive::spawn_local(async move {
                            match crate::db::ui_ops::create_new_page(title, false).await {
                                Ok(page_id) => main_for_inserting_link_to_existing_page_at_position(
                                    open,
                                    at.block_id,
                                    at.position_last_selected,
                                    page_id,
                                ),
                                Err(e) => show_popup(format!("Error creating page: {:?}", e)),
                            }
                        });
                    }
                />
            })
        }}
    }
}

/// Where a marker may go: the caret's block, unless that block is a group
/// title (markers skip group_start text).
fn marker_target(
    last_edit: &RwSignal<LastEditInfo>,
    blocks: &Signal<Vec<Block>>,
) -> Option<(String, usize)> {
    let at = last_edit.get_untracked();
    if at.block_id.is_empty() {
        show_popup("Click into a block first, then place the marker.");
        return None;
    }
    let rows = blocks.get_untracked();
    if let Some(row) = rows.iter().find(|b| b.block_id == at.block_id) {
        if matches!(
            crate::group_structure::kind_of(row),
            crate::group_structure::RowKind::GroupStart { .. }
        ) {
            show_popup("A marker cannot be placed in a group title.");
            return None;
        }
    }
    Some((at.block_id, at.position_last_selected))
}

/// Caret goes back to where the user last was, if they were anywhere.
fn put_caret_back_where_it_was(last_edit: RwSignal<LastEditInfo>) {
    let at = last_edit.get_untracked();
    if !at.block_id.is_empty() {
        focus::at_pos(at.block_id, at.position_last_selected);
    }
}

/// ctrl + e opens the special menu, pressing it again closes it and puts the caret back.
fn toggle_special_menu_when_user_presses_ctrl_e(last_edit: RwSignal<LastEditInfo>) {
    let handle = window_event_listener(keydown, move |ev: KeyboardEvent| {
        if ev.ctrl_key() && ev.key() == "e" {
            //these two stop the browser's own hotkey from winning
            ev.prevent_default();
            ev.stop_propagation();
            if plexget_special_menu_is_open_untracked() {
                close_special_menu();
                put_caret_back_where_it_was(last_edit);
            } else {
                plexset_special_menu_is_open(true);
            }
        }
    });
    on_cleanup(move || handle.remove());
}
