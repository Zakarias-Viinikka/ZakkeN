use std::sync::Arc;

use leptos::prelude::*;
use my_yrs_lib::BossOfYrs;

use crate::complex_state::Block;
use crate::leptos_components::small_components::popup::show_popup;

#[derive(Clone, Copy)]
pub struct Page {
    pub page_id: RwSignal<String>,
    pub boss_of_yrs: RwSignal<Option<Arc<BossOfYrs>>>,
    pub blocks: RwSignal<Vec<Block>>,
    pub page_state: RwSignal<PageLoadState>,
    pub preload_request: RwSignal<Option<String>>,
    pub preload_response: RwSignal<Option<Vec<Block>>>,
}

#[derive(Clone, Copy, Debug, PartialEq, Eq)]
pub enum PageLoadState {
    Loading,
    PreloadLoaded(usize),
    Loaded,
    Online,
    Offline,
    LoadFailed,
}

#[derive(Clone, Copy)]
pub struct OpenPages {
    pub page1: Page,
    /// The right column. An empty page_id means nothing is open there.
    pub page2: Page,
    pub two_pages: RwSignal<bool>,
}

impl Page {
    pub fn new(page_id: String) -> Self {
        Self {
            page_id: RwSignal::new(page_id),
            boss_of_yrs: RwSignal::new(None),
            blocks: RwSignal::new(Vec::new()),
            page_state: RwSignal::new(PageLoadState::Loading),
            preload_request: RwSignal::new(None),
            preload_response: RwSignal::new(None),
        }
    }

    /// Points this slot at another page and starts it from scratch.
    fn reset_to(&self, page_id: String) {
        let page = *self;
        batch(move || {
            page.page_id.set(page_id);
            page.boss_of_yrs.set(None);
            page.blocks.set(Vec::new());
            page.preload_request.set(None);
            page.preload_response.set(None);
            page.page_state.set(PageLoadState::Loading);
        });
    }
}

impl OpenPages {
    pub fn open_right(&self, page_id: String) {
        // The same page twice would put two editors on every block.
        if self.page1.page_id.get_untracked() == page_id {
            show_popup("That page is already open on the left.");
            return;
        }
        self.page2.reset_to(page_id);
    }

    pub fn close_right(&self) {
        self.page2.reset_to(String::new());
    }

    pub fn boss_for_page(&self, page_id: &str) -> Option<Arc<BossOfYrs>> {
        self.page_by_id(page_id)?.boss_of_yrs.get_untracked()
    }

    pub fn page_by_id(&self, page_id: &str) -> Option<Page> {
        [self.page1, self.page2]
            .into_iter()
            .find(|p| p.page_id.get_untracked() == page_id)
    }

    pub fn page_for_block(&self, block_id: &str) -> Option<Page> {
        [self.page1, self.page2].into_iter().find(|p| {
            p.blocks
                .get_untracked()
                .iter()
                .any(|b| b.block_id == block_id)
        })
    }

    /// The blocks of whichever open page holds `block_id`. None when neither does.
    pub fn get_blocks_for_page_with_specific_block(&self, block_id: &str) -> Option<Vec<Block>> {
        Some(self.page_for_block(block_id)?.blocks.get_untracked())
    }

    pub fn page_and_boss_for_block(&self, block_id: &str) -> Option<(Arc<BossOfYrs>, Page)> {
        let page = self.page_for_block(block_id)?;
        let boss = page.boss_of_yrs.get_untracked()?;
        Some((boss, page))
    }
}