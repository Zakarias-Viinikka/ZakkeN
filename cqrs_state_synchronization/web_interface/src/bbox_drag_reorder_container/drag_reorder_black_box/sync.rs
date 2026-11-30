use leptos::prelude::*;
use std::collections::HashMap;
use std::sync::Arc;

use super::black_box_state::BlackBoxState;
use super::cascade::release_pass;
use super::layout::{Block, Phase, commit, UNMEASURED_HEIGHT};
use super::rebuild::rebuild_world;
use super::types::PageInput;
use super::write_back::{clear_drag_visuals, write_back};
use crate::complex_state::BlockRow;

enum SingleChange {
    Removed(String),
    Added(String),
}

pub(crate) fn sync_from_props(
    pages: Signal<Vec<PageInput>>,
    blocks: Signal<Vec<BlockRow>>,
    state: &BlackBoxState,
) {
    let incoming_pages = pages.get();
    let incoming_blocks = blocks.get();

    let content_updates: Vec<(ArcRwSignal<String>, String)> = {
        let inner = state.store.borrow();
        let mut out = Vec::new();
        for incoming in &incoming_blocks {
            if let Some(b) = inner
                .blocks
                .iter()
                .find(|b| b.block_id.as_ref() == incoming.block_id.as_str())
            {
                if b.content.get_untracked() != incoming.content {
                    out.push((b.content.clone(), incoming.content.clone()));
                }
            }
        }
        out
    };
    for (sig, text) in content_updates {
        sig.set(text);
    }

    let incoming_pids = incoming_pages
        .iter()
        .map(|p| p.page_id.clone())
        .collect::<Vec<_>>();
    let mut incoming_arrangement = Vec::new();
    for page in &incoming_pages {
        let page_blocks = incoming_blocks
            .iter()
            .filter(|b| b.page_id == page.page_id)
            .map(|b| b.block_id.clone())
            .collect::<Vec<_>>();
        incoming_arrangement.push(page_blocks);
    }

    let current_pids = state.current_page_ids.get_untracked();
    let current_arrangement = {
        let inner = state.store.borrow();
        let pc = state.page_count.get_untracked();
        let mut out = Vec::with_capacity(pc);
        for p in 0..pc {
            out.push(
                state
                    .rapier
                    .page_order(p)
                    .into_iter()
                    .map(|id| {
                        inner
                            .blocks
                            .iter()
                            .find(|b| b.internal_id == id)
                            .map(|b| b.block_id.to_string())
                            .unwrap_or_default()
                    })
                    .collect::<Vec<_>>(),
            );
        }
        out
    };

    if incoming_pids == current_pids && incoming_arrangement == current_arrangement {
        return;
    }

    if incoming_pids == current_pids {
        if let Some(change) = single_block_change(&incoming_arrangement, &current_arrangement) {
            match change {
                SingleChange::Removed(id) => {
                    fast_delete(
                        state,
                        id,
                        &incoming_pages,
                        &incoming_arrangement,
                        incoming_pids,
                    );
                }
                SingleChange::Added(id) => {
                    fast_add(
                        state,
                        id,
                        &incoming_pages,
                        &incoming_arrangement,
                        &incoming_blocks,
                        incoming_pids,
                    );
                }
            }
            return;
        }
    }

    full_rebuild(state, &incoming_pages, &incoming_blocks, incoming_pids);
}

fn single_block_change(
    incoming: &[Vec<String>],
    current: &[Vec<String>],
) -> Option<SingleChange> {
    if incoming.len() != current.len() {
        return None;
    }
    let mut change: Option<SingleChange> = None;
    let mut changed_pages = 0;
    for (inc, cur) in incoming.iter().zip(current.iter()) {
        if inc == cur {
            continue;
        }
        changed_pages += 1;
        if changed_pages > 1 {
            return None;
        }
        change = Some(one_block_diff(inc, cur)?);
    }
    if changed_pages == 1 { change } else { None }
}

fn one_block_diff(inc: &[String], cur: &[String]) -> Option<SingleChange> {
    if cur.len() == inc.len() + 1 {
        detect_single_extra(cur, inc, SingleChange::Removed)
    } else if inc.len() == cur.len() + 1 {
        detect_single_extra(inc, cur, SingleChange::Added)
    } else {
        None
    }
}

fn detect_single_extra(
    longer: &[String],
    shorter: &[String],
    wrap: fn(String) -> SingleChange,
) -> Option<SingleChange> {
    let mut j = 0;
    let mut extra = None;
    for item in longer {
        if j < shorter.len() && &shorter[j] == item {
            j += 1;
        } else if extra.is_none() {
            extra = Some(item.clone());
        } else {
            return None;
        }
    }
    if j == shorter.len() { extra.map(wrap) } else { None }
}

fn fast_delete(
    state: &BlackBoxState,
    removed_block_id: String,
    incoming_pages: &[PageInput],
    incoming_arrangement: &[Vec<String>],
    incoming_pids: Vec<String>,
) {
    {
        let mut inner = state.store.borrow_mut();
        inner
            .blocks
            .retain(|b| b.block_id.as_ref() != removed_block_id.as_str());
        let orders: Vec<Vec<usize>> = {
            let id_of: HashMap<&str, usize> = inner
                .blocks
                .iter()
                .map(|b| (b.block_id.as_ref(), b.internal_id))
                .collect();
            incoming_arrangement
                .iter()
                .map(|page| {
                    page.iter()
                        .filter_map(|bid| id_of.get(bid.as_str()).copied())
                        .collect()
                })
                .collect()
        };
        commit(&mut inner.blocks, &orders, &[]);
        release_pass(&mut inner.blocks);
    }
    finish_sync(state, incoming_pages, incoming_pids);
}

fn fast_add(
    state: &BlackBoxState,
    added_block_id: String,
    incoming_pages: &[PageInput],
    incoming_arrangement: &[Vec<String>],
    incoming_blocks: &[BlockRow],
    incoming_pids: Vec<String>,
) {
    let Some(added_row) = incoming_blocks.iter().find(|b| b.block_id == added_block_id) else {
        return;
    };

    {
        let mut inner = state.store.borrow_mut();
        let internal_id = inner.next_id;
        inner.next_id += 1;
        inner.id_map.insert(added_row.block_id.clone(), internal_id);
        inner.blocks.push(Block {
            internal_id,
            block_id: Arc::from(added_row.block_id.as_str()),
            content: ArcRwSignal::new(added_row.content.clone()),
            x: 0.0,
            y: 0.0,
            target_y: 0.0,
            vel: 0.0,
            h: UNMEASURED_HEIGHT,
            phase: Phase::Idle,
            prev: None,
            ghost: false,
            measured: false,
            is_title: added_row.is_title,
        });
        let orders: Vec<Vec<usize>> = {
            let id_of: HashMap<&str, usize> = inner
                .blocks
                .iter()
                .map(|b| (b.block_id.as_ref(), b.internal_id))
                .collect();
            incoming_arrangement
                .iter()
                .map(|page| {
                    page.iter()
                        .filter_map(|bid| id_of.get(bid.as_str()).copied())
                        .collect()
                })
                .collect()
        };
        commit(&mut inner.blocks, &orders, &[internal_id]);
        release_pass(&mut inner.blocks);
    }
    finish_sync(state, incoming_pages, incoming_pids);
}

fn full_rebuild(
    state: &BlackBoxState,
    incoming_pages: &[PageInput],
    incoming_blocks: &[BlockRow],
    incoming_pids: Vec<String>,
) {
    let new_boxes: Vec<Block> = {
        let mut inner = state.store.borrow_mut();
        let mut out = Vec::new();
        for page in incoming_pages {
            for block in incoming_blocks {
                if block.page_id != page.page_id {
                    continue;
                }
                let internal_id = if let Some(&id) = inner.id_map.get(&block.block_id) {
                    id
                } else {
                    let id = inner.next_id;
                    inner.next_id += 1;
                    inner.id_map.insert(block.block_id.clone(), id);
                    id
                };
                let existing = inner
                    .blocks
                    .iter()
                    .find(|b| b.internal_id == internal_id)
                    .cloned();
                if let Some(mut e) = existing {
                    e.is_title = block.is_title;
                    out.push(e);
                } else {
                    out.push(Block {
                        internal_id,
                        block_id: Arc::from(block.block_id.as_str()),
                        content: ArcRwSignal::new(block.content.clone()),
                        x: 0.0,
                        y: 0.0,
                        target_y: 0.0,
                        vel: 0.0,
                        h: UNMEASURED_HEIGHT,
                        phase: Phase::Idle,
                        prev: None,
                        ghost: false,
                        measured: false,
                        is_title: block.is_title,
                    });
                }
            }
        }
        out
    };

    {
        let mut inner = state.store.borrow_mut();
        inner.blocks = new_boxes;
        let orders: Vec<Vec<usize>> = {
            let id_of: HashMap<&str, usize> = inner
                .blocks
                .iter()
                .map(|b| (b.block_id.as_ref(), b.internal_id))
                .collect();
            incoming_pages
                .iter()
                .map(|p| {
                    incoming_blocks
                        .iter()
                        .filter(|b| b.page_id == p.page_id)
                        .map(|b| id_of[b.block_id.as_str()])
                        .collect()
                })
                .collect()
        };
        let snap_ids: Vec<usize> = inner.blocks.iter().map(|b| b.internal_id).collect();
        commit(&mut inner.blocks, &orders, &snap_ids);
    }
    finish_sync(state, incoming_pages, incoming_pids);
}

fn finish_sync(state: &BlackBoxState, incoming_pages: &[PageInput], incoming_pids: Vec<String>) {
    state.page_count.set(incoming_pages.len());
    state.current_page_ids.set(incoming_pids);

    write_back(state);

    let pc = incoming_pages.len();
    {
        let inner = state.store.borrow();
        rebuild_world(&state.rapier, &inner.blocks, pc);
    }

    clear_drag_visuals(&state.store, state.drag, state.rect_drag);

    if let Some(stored_id) = state.stored.get_untracked() {
        let exists = state
            .store
            .borrow()
            .blocks
            .iter()
            .any(|b| b.internal_id == stored_id);
        if !exists {
            state.stored.set(None);
        }
    }
}