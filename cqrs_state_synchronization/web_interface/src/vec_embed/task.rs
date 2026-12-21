use gloo_timers::future::TimeoutFuture;
use leptos::prelude::*;
use leptos::task::spawn_local;

use crate::page_state::{OpenPages, Page};
use crate::vec_embed::recalc::recalc_page_from_block_texts;

const RECALC_EVERY_MS: u32 = 60_000;

pub fn spawn_task_to_recalc_vec_embeddings_every_minute(open_pages: OpenPages) {
    spawn_local(async move {
        loop {
            TimeoutFuture::new(RECALC_EVERY_MS).await;
            recalc_open_pages(open_pages).await;
        }
    });
}

async fn recalc_open_pages(open_pages: OpenPages) {
    recalc_page(open_pages.page1).await;
    if let Some(page2) = open_pages.page2.get_untracked() {
        recalc_page(page2).await;
    }
}

async fn recalc_page(page: Page) {
    let block_texts: Vec<String> = page
        .blocks
        .get_untracked()
        .into_iter()
        .map(|b| b.content)
        .collect();
    recalc_page_from_block_texts(page.page_id.get_untracked(), block_texts).await;
}
