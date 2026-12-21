use leptos::logging::log;

use crate::complex_state::batcher_handle;
use crate::db::reads_wrapper::blocks::get_all_blocks_for_page;
use crate::db::reads_wrapper::pages::get_all_page_ids;
use crate::db::ui_ops::update_vec_embed;
use crate::vec_embed::generate_embedding_for_page_via_server::generate_embedding_for_page_via_server;

/// Fetches an embedding for the given block texts and saves it to the page's
/// `vec_embed` column. Failures only console log.
pub async fn recalc_page_from_block_texts(page_id: String, block_texts: Vec<String>) {
    if block_texts.is_empty() {
        return;
    }
    let bytes = match generate_embedding_for_page_via_server(&block_texts).await {
        Ok(bytes) => bytes,
        Err(e) => {
            log!("vec_embed: embed request for page {page_id} failed: {e}");
            return;
        }
    };
    if let Err(e) = update_vec_embed(page_id.clone(), bytes).await {
        log!("vec_embed: saving vec_embed for page {page_id} failed: {e:?}");
    }
}

/// Recalcs vec_embed for every page in the db, reading blocks from the db.
pub async fn recalc_all_pages() -> Result<(), String> {
    batcher_handle::flush_now()
        .await
        .map_err(|e| format!("flushing the batcher failed: {e:?}"))?;
    let page_ids = get_all_page_ids().await.map_err(|e| format!("{e:?}"))?;
    for page_id in page_ids {
        let blocks = get_all_blocks_for_page(page_id.clone())
            .await
            .map_err(|e| format!("reading blocks of page {page_id} failed: {e:?}"))?;
        let block_texts: Vec<String> = blocks.into_iter().map(|b| b.content).collect();
        recalc_page_from_block_texts(page_id, block_texts).await;
    }
    Ok(())
}
