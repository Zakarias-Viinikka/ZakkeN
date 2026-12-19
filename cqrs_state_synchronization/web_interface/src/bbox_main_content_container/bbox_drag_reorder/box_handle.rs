use leptos::prelude::ArcRwSignal;
use std::sync::Arc;

/// Per-box render handles.
///
/// Every signal here is an `ArcRwSignal`, not an `RwSignal`. `RwSignal::new`
/// registers the signal with the current reactive owner; `write_back` creates
/// handles inside the `sync_from_props` `Effect`, so a plain `RwSignal` would
/// be disposed the next time that effect re-runs (every add/remove/reorder),
/// and the next `handle.x.get_untracked()` would panic with
/// "reactive value ... has already been disposed". `ArcRwSignal` is not
/// owner-scoped: its lifetime is only tied to its `Arc` count, which is what
/// the handle store needs.
#[derive(Clone)]
pub(crate) struct BoxHandle {
    pub(crate) block_id: Arc<str>,
    pub(crate) content: ArcRwSignal<String>,
    pub(crate) x: ArcRwSignal<f32>,
    pub(crate) y: ArcRwSignal<f32>,
    pub(crate) ghost: ArcRwSignal<bool>,
    pub(crate) measured: ArcRwSignal<bool>,
    pub(crate) is_title: ArcRwSignal<bool>,
    pub(crate) dragging: ArcRwSignal<bool>,
    pub(crate) hidden: ArcRwSignal<bool>,
    pub(crate) in_group: ArcRwSignal<bool>,
    pub(crate) group_row: ArcRwSignal<bool>,
    pub(crate) group_start: ArcRwSignal<bool>,
}

impl BoxHandle {
    pub(crate) fn new(block_id: Arc<str>, content: ArcRwSignal<String>) -> Self {
        Self {
            block_id,
            content,
            x: ArcRwSignal::new(0.0),
            y: ArcRwSignal::new(0.0),
            ghost: ArcRwSignal::new(false),
            measured: ArcRwSignal::new(false),
            is_title: ArcRwSignal::new(false),
            dragging: ArcRwSignal::new(false),
            hidden: ArcRwSignal::new(false),
            in_group: ArcRwSignal::new(false),
            group_row: ArcRwSignal::new(false),
            group_start: ArcRwSignal::new(false),
        }
    }
}
