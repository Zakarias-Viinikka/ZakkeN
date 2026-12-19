use leptos::prelude::*;
use std::collections::HashMap;
use std::sync::Arc;
use std::sync::atomic::{AtomicBool, Ordering};

use crate::leptos_components::small_components::popup::{PopupKind, show_popup_as};

use super::black_box_state::BlackBoxState;
use super::cascade::release_pass;
use super::layout::{LayoutBlock, Phase, UNMEASURED_HEIGHT, commit};
use super::rebuild::rebuild_world;
use super::types::PageInput;
use super::write_back::{clear_drag_visuals, write_back};
use crate::complex_state::Block;
use crate::group_structure::{RowKind, group_spans_from_kinds, kind_of};

#[derive(Clone, Copy, Default)]
struct RowFlags {
    hidden: bool,
    in_group: bool,
    group_row: bool,
    group_start: bool,
}

/// For the given page rows: a collapsed group hides its children and its
/// group_end (only the group_start header stays visible); children of a group
/// are indented; a group_start or group_end is a group row.
fn group_flags_per_block(incoming_blocks: &[Block]) -> HashMap<String, RowFlags> {
    let mut by_page: HashMap<&str, Vec<&Block>> = HashMap::new();
    for row in incoming_blocks {
        by_page.entry(row.page_id.as_str()).or_default().push(row);
    }
    let mut flags = HashMap::new();
    for (_, rows) in by_page {
        let kinds: Vec<RowKind> = rows.iter().map(|r| kind_of(r)).collect();
        let spans = group_spans_from_kinds(&kinds);
        for (i, row) in rows.iter().enumerate() {
            let mut f = RowFlags::default();
            f.group_row = matches!(kinds[i], RowKind::GroupEnd { .. });
            f.group_start = matches!(kinds[i], RowKind::GroupStart { .. });
            for s in &spans {
                if s.start_idx < i && i <= s.end_idx && s.hide_group {
                    f.hidden = true;
                }
                if s.start_idx < i && i < s.end_idx {
                    f.in_group = true;
                }
            }
            if row.is_title {
                f.hidden = false;
            }
            flags.insert(row.block_id.clone(), f);
        }
    }
    flags
}

fn group_members_per_start(incoming_blocks: &[Block]) -> HashMap<String, Vec<String>> {
    let mut by_page: HashMap<&str, Vec<&Block>> = HashMap::new();
    for row in incoming_blocks {
        by_page.entry(row.page_id.as_str()).or_default().push(row);
    }
    let mut out = HashMap::new();
    for (_, rows) in by_page {
        let kinds: Vec<RowKind> = rows.iter().map(|r| kind_of(r)).collect();
        for s in group_spans_from_kinds(&kinds) {
            out.insert(
                rows[s.start_idx].block_id.clone(),
                rows[s.start_idx..=s.end_idx]
                    .iter()
                    .map(|r| r.block_id.clone())
                    .collect(),
            );
        }
    }
    out
}

fn apply_group_flags_to_store(
    inner: &mut super::box_store::Inner,
    flags: &HashMap<String, RowFlags>,
) -> bool {
    let mut changed = false;
    for b in inner.blocks.iter_mut() {
        let f = flags.get(b.block_id.as_ref()).copied().unwrap_or_default();
        if b.hidden != f.hidden
            || b.in_group != f.in_group
            || b.group_row != f.group_row
            || b.group_start != f.group_start
        {
            b.hidden = f.hidden;
            b.in_group = f.in_group;
            b.group_row = f.group_row;
            b.group_start = f.group_start;
            changed = true;
        }
    }
    changed
}

enum SingleChange {
    Removed(String),
    Added(String),
}

pub(crate) fn sync_from_props(
    pages: Signal<Vec<PageInput>>,
    blocks: Signal<Vec<Block>>,
    state: &BlackBoxState,
) {
    let incoming_pages = pages.get();
    let incoming_blocks = blocks.get();

    // Indexed, not scanned. `blocks` changes on every keystroke, so this runs
    // per character typed; a linear find per incoming block made it O(N²) over
    // a page. One pass builds the index, then each incoming block is a lookup.
    let content_updates: Vec<(ArcRwSignal<String>, String)> = {
        let inner = state.store.borrow();
        let by_block_id: HashMap<&str, &LayoutBlock> = inner
            .blocks
            .iter()
            .map(|b| (b.block_id.as_ref(), b))
            .collect();
        let mut out = Vec::new();
        for incoming in &incoming_blocks {
            if let Some(b) = by_block_id.get(incoming.block_id.as_str()) {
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

    let flags = group_flags_per_block(&incoming_blocks);
    let group_members = group_members_per_start(&incoming_blocks);
    let flags_changed = {
        let mut inner = state.store.borrow_mut();
        inner.group_members_of_start = group_members;
        apply_group_flags_to_store(&mut inner, &flags)
    };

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
    let mut unknown_internal_ids: Vec<(usize, usize)> = Vec::new();
    let current_arrangement = {
        let inner = state.store.borrow();
        let pc = state.page_count.get_untracked();
        let by_internal_id: HashMap<usize, &str> = inner
            .blocks
            .iter()
            .map(|b| (b.internal_id, b.block_id.as_ref()))
            .collect();
        let mut out = Vec::with_capacity(pc);
        for p in 0..pc {
            let mut page_ids = Vec::with_capacity(inner.blocks.len());
            for id in state.rapier.page_order(p) {
                match by_internal_id.get(&id) {
                    Some(block_id) => page_ids.push((*block_id).to_string()),
                    None => {
                        // Substituted rather than dropped, so the hole still reads as
                        // a difference and forces the full rebuild, and so the gap is
                        // visible in the arrangement. Reported after the borrow ends.
                        unknown_internal_ids.push((p, id));
                        page_ids.push(String::new());
                    }
                }
            }
            out.push(page_ids);
        }
        out
    };
    if !unknown_internal_ids.is_empty() {
        report_unknown_internal_ids(&unknown_internal_ids, state, &incoming_pids);
    }

    if incoming_pids == current_pids && incoming_arrangement == current_arrangement {
        if flags_changed {
            let pc = state.page_count.get_untracked();
            {
                let mut inner = state.store.borrow_mut();
                let existing: std::collections::HashSet<usize> =
                    inner.blocks.iter().map(|b| b.internal_id).collect();
                let orders: Vec<Vec<usize>> = (0..pc)
                    .map(|p| {
                        state
                            .rapier
                            .page_order(p)
                            .into_iter()
                            .filter(|id| existing.contains(id))
                            .collect()
                    })
                    .collect();
                commit(&mut inner.blocks, &orders, &[]);
            }
            finish_sync(state, &incoming_pages, incoming_pids);
        }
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
                        &flags,
                    );
                }
            }
            return;
        }
    }

    full_rebuild(state, &incoming_pages, &incoming_blocks, incoming_pids);
}

fn single_block_change(incoming: &[Vec<String>], current: &[Vec<String>]) -> Option<SingleChange> {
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
    if j == shorter.len() {
        extra.map(wrap)
    } else {
        None
    }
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
        // Drop the map entry with the block. Keeping it means a block that
        // comes back in a later full_rebuild gets its old internal id back;
        // if the removal hasn't been flushed through `ids` yet, the child
        // that is still mounted keeps the handle write_back just pruned and
        // its old content signal, and the editor goes dead.
        inner.id_map.remove(&removed_block_id);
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
    incoming_blocks: &[Block],
    incoming_pids: Vec<String>,
    flags: &HashMap<String, RowFlags>,
) {
    let Some(added_row) = incoming_blocks
        .iter()
        .find(|b| b.block_id == added_block_id)
    else {
        return;
    };

    let already_present = {
        let inner = state.store.borrow();
        inner
            .blocks
            .iter()
            .any(|b| b.block_id.as_ref() == added_row.block_id.as_str())
    };
    if already_present {
        // The diff said this block is new, but the store already has it.
        // That is only reachable when `page_order` came back short by
        // exactly one block: the block exists, rapier just didn't report it,
        // so a real add elsewhere made this one look added too. Pushing a
        // second copy would give one block id two internal ids, two handles
        // and two mounted editors, so don't — rebuild from the props instead,
        // which recomputes the whole arrangement and rebuilds the world with
        // it. That repairs the short `page_order` that caused this.
        report_duplicate_add(&added_row.block_id, state);
        full_rebuild(state, &incoming_pages, &incoming_blocks, incoming_pids);
        return;
    }

    {
        let mut inner = state.store.borrow_mut();
        let internal_id = inner.next_id;
        inner.next_id += 1;
        inner.id_map.insert(added_row.block_id.clone(), internal_id);
        inner.blocks.push(LayoutBlock {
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
            hidden: false,
            in_group: false,
            group_row: false,
            group_start: false,
        });
        apply_group_flags_to_store(&mut inner, flags);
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
    incoming_blocks: &[Block],
    incoming_pids: Vec<String>,
) {
    let flags = group_flags_per_block(incoming_blocks);
    let new_boxes: Vec<LayoutBlock> = {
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
                let f = flags
                    .get(block.block_id.as_str())
                    .copied()
                    .unwrap_or_default();
                let existing = inner
                    .blocks
                    .iter()
                    .find(|b| b.internal_id == internal_id)
                    .cloned();
                if let Some(mut e) = existing {
                    e.is_title = block.is_title;
                    e.hidden = f.hidden;
                    e.in_group = f.in_group;
                    e.group_row = f.group_row;
                    e.group_start = f.group_start;
                    out.push(e);
                } else {
                    out.push(LayoutBlock {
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
                        hidden: f.hidden,
                        in_group: f.in_group,
                        group_row: f.group_row,
                        group_start: f.group_start,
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

/// Rapier handed back an internal id that no block in the store has.
///
/// Nothing is supposed to allow that. Every path that changes the block list
/// calls `rebuild_world` before anything reads `page_order` again, so a
/// collider should never outlive its block. When it happens the arrangement
/// comes back with a hole where the block should be, which reads as a
/// structural change and forces a full rebuild — and `finish_sync` runs
/// `clear_drag_visuals`, so it can drop a drag that's in progress.
///
/// This runs from `sync_from_props`, which runs on every keystroke, so the
/// popup is one-shot per page load and every occurrence is logged. The
/// popup exists because the failure is silent otherwise: the page looks fine,
/// the drag just stops working.
fn report_unknown_internal_ids(
    unknown: &[(usize, usize)],
    state: &BlackBoxState,
    incoming_pids: &[String],
) {
    static ALREADY_SHOWN: AtomicBool = AtomicBool::new(false);

    let (block_count, block_ids) = {
        let inner = state.store.borrow();
        (
            inner.blocks.len(),
            inner
                .blocks
                .iter()
                .map(|b| b.internal_id)
                .collect::<Vec<_>>(),
        )
    };
    let page_count = state.page_count.get_untracked();

    leptos::logging::error!(
        "sync_from_props (bbox_drag_reorder_container/drag_reorder_black_box/sync.rs): \
         {} id(s) from rapier's page order had no block in the store. \
         page_count={page_count} client_pages={} block_count={block_count} known_ids={block_ids:?} unknown={unknown:?}",
        unknown.len(),
        incoming_pids.len()
    );

    if ALREADY_SHOWN.swap(true, Ordering::Relaxed) {
        return;
    }

    let mut detail = String::new();
    for (page, internal_id) in unknown {
        detail.push_str(&format!(
            "\n  page {page}, internal id {internal_id} — no block with that id"
        ));
    }

    show_popup_as(
        PopupKind::Error,
        format!(
            "The drag box is out of step with its block list\n\n\
             This isn't supposed to happen. The drag box asked the physics world \
             where the blocks are and got back {} id(s) it has no block for. \
             Everything that changes the block list rebuilds the physics world \
             first, so it should never disagree.\n\n\
             What it does as a side effect: the page looks like it changed shape, \
             so the whole drag layout gets rebuilt. If you were mid-drag, the drag \
             is dropped even though your mouse button is still down.\n\n\
             What to report\n\
             - that you saw this popup\n\
             - what you had just done (typed, dragged, deleted, merged)\n\
             - how many blocks were on the page\n\n\
             Details\n\
               pages on screen: {page_count}\n\
               pages the app knows about: {}\n\
               blocks in the drag box: {block_count}\n\
               known internal ids: {block_ids:?}\
             {detail}\n\n\
             The same details are in the browser console.",
            unknown.len(),
            incoming_pids.len()
        ),
    );
}

/// `fast_add` was handed a block id the store already holds.
///
/// Only reachable when `page_order` came back short by exactly one block, so a
/// genuine add elsewhere made an existing block look new too. Without this
/// check it would be pushed as a second `Block` with a second internal id,
/// which means two handles, two mounted editors and one block id.
///
/// The caller falls back to `full_rebuild`, which is why this is a report and
/// not a failure. One-shot per page load for the same reason as
/// `report_unknown_internal_ids`: this path runs on every keystroke.
fn report_duplicate_add(block_id: &str, state: &BlackBoxState) {
    static ALREADY_SHOWN: AtomicBool = AtomicBool::new(false);

    let (block_count, known_ids) = {
        let inner = state.store.borrow();
        (
            inner.blocks.len(),
            inner
                .blocks
                .iter()
                .map(|b| b.internal_id)
                .collect::<Vec<_>>(),
        )
    };
    let page_count = state.page_count.get_untracked();
    let client_pages = state.current_page_ids.get_untracked().len();

    leptos::logging::error!(
        "sync_from_props (bbox_drag_reorder_container/drag_reorder_black_box/sync.rs): \
         fast_add for block {block_id:?} but the store already has a block with that id. \
         Fell back to full_rebuild. page_count={page_count} client_pages={client_pages} \
         block_count={block_count} known_ids={known_ids:?}"
    );

    if ALREADY_SHOWN.swap(true, Ordering::Relaxed) {
        return;
    }

    show_popup_as(
        PopupKind::Error,
        format!(
            "The drag box tried to add a block it already had\n\n\
             This isn't supposed to happen. A block on the page was reported as new \
             while a block with the same id was already on screen. Left alone that \
             would put two editors on one block, so the layout was rebuilt from \
             scratch instead. Nothing was lost.\n\n\
             What to report\n\
             - that you saw this popup\n\
             - what you had just done (added a block, dragged, merged, split)\n\
             - how many blocks were on the page\n\n\
             Details\n\
               block id: {block_id}\n\
               pages on screen: {page_count}\n\
               pages the app knows about: {client_pages}\n\
               blocks in the drag box: {block_count}\n\
               known internal ids: {known_ids:?}\n\n\
             The same details are in the browser console.",
        ),
    );
}
