use leptos::prelude::RwSignal;

use super::box_store::BoxStore;
use super::drag_state::{DragState, RectDragState};
use super::rapier_world::RapierWorld;

#[derive(Clone)]
pub(crate) struct BlackBoxState {
    pub(crate) store: BoxStore,
    /// Block internal ids in truth-vec order. Changes only on add,
    /// remove and reorder. The view iterates this; each For child looks
    /// its own handle up through `BoxStore::get_handle` on mount.
    pub(crate) ids: RwSignal<Vec<usize>>,
    pub(crate) stage_height: RwSignal<f32>,
    pub(crate) page_count: RwSignal<usize>,
    pub(crate) current_page_ids: RwSignal<Vec<String>>,
    pub(crate) stored: RwSignal<Option<usize>>,
    pub(crate) drag: RwSignal<Option<DragState>>,
    pub(crate) rect_drag: RwSignal<Option<RectDragState>>,
    pub(crate) rapier: RapierWorld,
}
