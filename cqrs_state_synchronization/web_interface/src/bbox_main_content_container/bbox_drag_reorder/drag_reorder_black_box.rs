use leptos::ev;
use leptos::html::Div;
use leptos::prelude::*;
use std::time::Duration;
use wasm_bindgen::JsCast;
use wasm_bindgen::prelude::*;

use super::black_box_state::BlackBoxState;
use super::box_store::BoxStore;
use super::cascade::step;
use super::drag_state::{DragState, RectDragState};
use super::heights::apply_heights;
use super::layout::{
    BLOCK_W, PAGE_TOP, PAGE_W, RECT_H, RECT_HOME, RECT_W, VACUUM_W, page_panel_height, page_x,
    stage_width,
};
use super::mouse::{handle_mouse_move, handle_mouse_up};
use super::rapier_world::RapierWorld;
use super::sync::sync_from_props;
use super::types::{BlockRenderInput, MoveEvent, MoveGroupEvent, PageInput};
use super::write_back::clear_drag_visuals;
use crate::bbox_main_content_container::bbox_drag_reorder;
use crate::complex_state::Block;

#[component]
pub fn DragReorderBlackBox(
    #[prop(into)] pages: Signal<Vec<PageInput>>,
    #[prop(into)] blocks: Signal<Vec<Block>>,
    on_move: Callback<MoveEvent>,
    on_move_group: Callback<MoveGroupEvent>,
    #[prop(into)] render_block: Callback<BlockRenderInput, AnyView>,
) -> impl IntoView {
    let state = BlackBoxState {
        store: BoxStore::new(),
        ids: RwSignal::new(Vec::new()),
        stage_height: RwSignal::new(0.0),
        page_count: RwSignal::new(0),
        current_page_ids: RwSignal::new(Vec::new()),
        stored: RwSignal::new(None),
        drag: RwSignal::new(None),
        rect_drag: RwSignal::new(None),
        rapier: RapierWorld::new(),
    };

    let stage_ref = NodeRef::<Div>::new();
    let observer_stored: StoredValue<Option<web_sys::ResizeObserver>, LocalStorage> =
        StoredValue::new_local(None);

    {
        let state_obs = state.clone();
        let cb = Closure::<dyn FnMut(js_sys::Array, web_sys::ResizeObserver)>::new(
            move |entries: js_sys::Array, _obs: web_sys::ResizeObserver| {
                let mut pairs: Vec<(usize, f32)> = Vec::new();
                for i in 0..entries.length() {
                    let entry_val = entries.get(i);
                    let entry: web_sys::ResizeObserverEntry = entry_val.unchecked_into();
                    let target = entry.target();
                    let html: web_sys::HtmlElement = target.unchecked_into();
                    let h = html.offset_height() as f32;
                    if h < 1.0 {
                        continue;
                    }
                    let id_attr = html.get_attribute("data-id").unwrap_or_default();
                    if let Ok(id) = id_attr.parse::<usize>() {
                        pairs.push((id, h));
                    }
                }
                if pairs.is_empty() {
                    return;
                }
                apply_heights(pairs, &state_obs);
            },
        );
        let observer =
            web_sys::ResizeObserver::new(cb.as_ref().unchecked_ref()).expect("ResizeObserver::new");
        cb.forget();
        observer_stored.set_value(Some(observer));
    }

    {
        let state_effect = state.clone();
        Effect::new(move |_| {
            sync_from_props(pages, blocks, &state_effect);
        });
    }

    let interval_handle = {
        let state_interval = state.clone();
        set_interval_with_handle(
            move || {
                let did_work = {
                    let mut inner = state_interval.store.borrow_mut();
                    step(&mut inner.blocks)
                };
                if did_work {
                    bbox_drag_reorder::write_back::write_back(&state_interval);
                }
            },
            Duration::from_millis(16),
        )
        .expect("failed to set interval")
    };

    let on_mouse_move_fn = {
        let state_mm = state.clone();
        move |e: ev::MouseEvent| {
            handle_mouse_move(e, stage_ref, &state_mm);
        }
    };
    let on_mouse_up_fn = {
        let state_mu = state.clone();
        move |e: ev::MouseEvent| {
            handle_mouse_up(e, stage_ref, &state_mu, on_move, on_move_group);
        }
    };

    let mousemove_handle = window_event_listener(ev::mousemove, on_mouse_move_fn);
    let mouseup_handle = window_event_listener(ev::mouseup, on_mouse_up_fn);

    on_cleanup(move || {
        interval_handle.clear();
        mousemove_handle.remove();
        mouseup_handle.remove();
        observer_stored.with_value(|opt| {
            if let Some(o) = opt {
                o.disconnect();
            }
        });
    });

    let store_leave = state.store.clone();
    let store_for_children = state.store.clone();
    let store_view = state.store.clone();
    let ids_view = state.ids;
    let stage_height_view = state.stage_height;
    let page_count_view = state.page_count;
    let current_page_ids_view = state.current_page_ids;
    let stored_view = state.stored;
    let drag_view = state.drag;
    let rect_drag_view = state.rect_drag;

    view! {
        <>
            <style>{include_str!("drag_reorder_black_box.css")}</style>
            <div
                node_ref=stage_ref
                class="ps-stage"
                style:width=move || format!("{}px", stage_width(page_count_view.get()))
                style:height=move || format!("{}px", stage_height_view.get())
                on:mouseleave=move |_| {
                    clear_drag_visuals(&store_leave, drag_view, rect_drag_view);
                }
            >
                <For
                    each=move || current_page_ids_view.get()
                    key=|pid| pid.clone()
                    children=move |pid| {
                        // Tracked, not `get_untracked`. The child is keyed by page
                        // id, so it survives a reorder; a static `left` fixed at
                        // mount left the panel in its old column while the blocks
                        // and rapier regions moved to the new one.
                        let pid_for_left = pid.clone();
                        let left_now = move || {
                            let page_idx = current_page_ids_view
                                .get()
                                .iter()
                                .position(|p| p == &pid_for_left)
                                .unwrap_or(0);
                            format!("{}px", page_x(page_idx))
                        };
                        view! {
                            <div
                                class="ps-page-panel"
                                style:left=left_now
                                style:top=format!("{}px", PAGE_TOP)
                                style:width=format!("{}px", PAGE_W)
                                style:height=move || format!("{}px", page_panel_height(stage_height_view.get()))
                            >
                            </div>
                        }
                    }
                />
                <For
                    each=move || ids_view.get()
                    key=|id: &usize| *id
                    children=move |id: usize| {
                        let Some(handle) = store_for_children.get_handle(id) else {
                            return ().into_any();
                        };
                        let node_ref = NodeRef::<Div>::new();
                        let observer_for_mount = observer_stored;
                        let drag_child = drag_view;

                        Effect::new(move |_| {
                            let Some(el) = node_ref.get() else { return; };
                            observer_for_mount.with_value(|opt| {
                                if let Some(obs) = opt {
                                    let _ = obs.observe(&el);
                                }
                            });
                        });

                        let class_now = {
                            let handle_cls = handle.clone();
                            move || {
                                let mut c = String::from("ps-box");
                                if handle_cls.is_title.get() { c.push_str(" ps-box-title"); }
                                if handle_cls.ghost.get() { c.push_str(" ps-ghost"); }
                                if !handle_cls.measured.get() { c.push_str(" ps-unmeasured"); }
                                if handle_cls.dragging.get() { c.push_str(" ps-dragging"); }
                                if handle_cls.hidden.get() { c.push_str(" ps-box-hidden"); }
                                if handle_cls.in_group.get() { c.push_str(" ps-box-in-group"); }
                                if handle_cls.group_row.get() { c.push_str(" ps-box-group-row"); }
                                c
                            }
                        };

                        let left_now = {
                            let handle_left = handle.clone();
                            move || format!("{}px", handle_left.x.get())
                        };

                        let top_now = {
                            let handle_top = handle.clone();
                            move || format!("{}px", handle_top.y.get())
                        };

                        let handle_class = {
                            let handle_hc = handle.clone();
                            move || {
                                if handle_hc.is_title.get() || handle_hc.group_row.get() {
                                    "ps-handle ps-handle-pinned"
                                } else {
                                    "ps-handle"
                                }
                            }
                        };

                        let ghost_signal = {
                            let handle_g = handle.clone();
                            Signal::derive(move || handle_g.ghost.get())
                        };

                        let block_render_input = BlockRenderInput {
                            block_id: handle.block_id.to_string(),
                            content: handle.content.clone(),
                            ghost: ghost_signal,
                            is_title: handle.is_title.get_untracked(),
                        };
                        let rendered = render_block.run(block_render_input);

                        let state_handle = handle.clone();
                        let store_for_drag = store_for_children.clone();

                        view! {
                            <div
                                node_ref=node_ref
                                class=class_now
                                style:left=left_now
                                style:top=top_now
                                style:width=format!("{}px", BLOCK_W)
                                data-id=id
                            >
                                <div class=handle_class on:mousedown=move |e| {
                                    if state_handle.is_title.get_untracked()
                                        || state_handle.group_row.get_untracked()
                                    {
                                        return;
                                    }
                                    if let Some(stage) = stage_ref.get() {
                                        let rect = stage.get_bounding_client_rect();
                                        let mx = e.client_x() as f32 - rect.left() as f32;
                                        let my = e.client_y() as f32 - rect.top() as f32;
                                        let live = (
                                            state_handle.x.get_untracked(),
                                            state_handle.y.get_untracked(),
                                        );
                                        let group_other_ids: Vec<usize> =
                                            if state_handle.group_start.get_untracked() {
                                                let inner = store_for_drag.borrow();
                                                inner
                                                    .group_members_of_start
                                                    .get(state_handle.block_id.as_ref())
                                                    .map(|members| {
                                                        members
                                                            .iter()
                                                            .filter_map(|bid| {
                                                                inner.id_map.get(bid).copied()
                                                            })
                                                            .filter(|other| *other != id)
                                                            .collect()
                                                    })
                                                    .unwrap_or_default()
                                            } else {
                                                Vec::new()
                                            };
                                        for other in &group_other_ids {
                                            if let Some(h) = store_for_drag.get_handle(*other) {
                                                let origin = {
                                                    let inner = store_for_drag.borrow();
                                                    inner
                                                        .blocks
                                                        .iter()
                                                        .find(|b| b.internal_id == *other)
                                                        .map(|b| (b.x, b.y))
                                                };
                                                if let Some((ox, oy)) = origin {
                                                    h.x.set(mx - (live.0 - ox));
                                                    h.y.set(my - (live.1 - oy));
                                                    h.dragging.set(true);
                                                }
                                            }
                                        }
                                        state_handle.dragging.set(true);
                                        drag_child.set(Some(DragState {
                                            id,
                                            offset: (mx - live.0, my - live.1),
                                            current: live,
                                            moved: false,
                                            start: (mx, my),
                                            group_other_ids,
                                            origin: live,
                                        }));
                                        e.prevent_default();
                                    }
                                }>"::"</div>
                                {rendered}
                            </div>
                        }
                        .into_any()
                    }
                />
                <div class="ps-vacuum" style:left="0" style:top="0" style:width=format!("{}px", VACUUM_W) style:height="100%"></div>
                {let store_vacuum = store_view.clone();
                move || {
                    let s_id = stored_view.get()?;
                    let handle = store_vacuum.get_handle(s_id)?;
                    let content_val = handle.content.get();
                    let label: String = content_val.chars().take(10).collect();
                    let drag_rect = rect_drag_view;
                    Some(view! {
                        <div
                            class="ps-vacuum-rect"
                            style:left=move || format!("{}px", rect_drag_view.get().map(|r| r.current.0).unwrap_or(RECT_HOME.0))
                            style:top=move || format!("{}px", rect_drag_view.get().map(|r| r.current.1).unwrap_or(RECT_HOME.1))
                            style:width=format!("{}px", RECT_W)
                            style:height=format!("{}px", RECT_H)
                            on:mousedown=move |e| {
                                if let Some(stage) = stage_ref.get() {
                                    let rect = stage.get_bounding_client_rect();
                                    let mx = e.client_x() as f32 - rect.left() as f32;
                                    let my = e.client_y() as f32 - rect.top() as f32;
                                    drag_rect.set(Some(RectDragState {
                                        offset: (mx - RECT_HOME.0, my - RECT_HOME.1),
                                        current: RECT_HOME,
                                        moved: false,
                                        start: (mx, my),
                                    }));
                                    e.prevent_default();
                                }
                            }
                        >
                            <span class="ps-box-label">{label}</span>
                        </div>
                    })
                }}
            </div>
        </>
    }
}
