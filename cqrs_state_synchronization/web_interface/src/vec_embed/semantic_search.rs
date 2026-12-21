use crate::db::reads_wrapper::search::{get_all_page_vec_embeds, get_titles_for_page_ids};
use crate::vec_embed::generate_embedding_for_page_via_server::generate_embedding_for_page_via_server;

#[derive(Clone)]
pub struct SemanticSearchHit {
    pub page_id: String,
    pub title: String,
    pub score: f32,
}

/// Embeds the query and scores every page's stored vec_embed against it by
/// cosine similarity, best first.
pub async fn semantic_search(query: String) -> Result<Vec<SemanticSearchHit>, String> {
    let query_bytes = generate_embedding_for_page_via_server(&[query]).await?;
    let query_vector = bytes_to_f32s(&query_bytes);
    let stored = get_all_page_vec_embeds()
        .await
        .map_err(|e| format!("{e:?}"))?;
    if stored.is_empty() {
        return Err("no embeddings stored yet, click recalc all pages".to_string());
    }
    let mut hits: Vec<SemanticSearchHit> = stored
        .into_iter()
        .map(|(page_id, blob)| {
            let page_vector = bytes_to_f32s(&blob);
            SemanticSearchHit {
                page_id,
                title: String::new(),
                score: cosine_similarity(&query_vector, &page_vector),
            }
        })
        .collect();
    hits.sort_by(|a, b| b.score.total_cmp(&a.score));
    let page_ids: Vec<String> = hits.iter().map(|h| h.page_id.clone()).collect();
    let titles = get_titles_for_page_ids(page_ids)
        .await
        .map_err(|e| format!("{e:?}"))?;
    for hit in &mut hits {
        hit.title = titles
            .get(&hit.page_id)
            .cloned()
            .unwrap_or_else(|| hit.page_id.clone());
    }
    Ok(hits)
}

fn bytes_to_f32s(bytes: &[u8]) -> Vec<f32> {
    bytes
        .chunks_exact(4)
        .map(|c| f32::from_le_bytes([c[0], c[1], c[2], c[3]]))
        .collect()
}

fn cosine_similarity(a: &[f32], b: &[f32]) -> f32 {
    if a.is_empty() || a.len() != b.len() {
        return 0.0;
    }
    let dot: f32 = a.iter().zip(b).map(|(x, y)| x * y).sum();
    let norm_a = a.iter().map(|x| x * x).sum::<f32>().sqrt();
    let norm_b = b.iter().map(|x| x * x).sum::<f32>().sqrt();
    if norm_a == 0.0 || norm_b == 0.0 {
        return 0.0;
    }
    dot / (norm_a * norm_b)
}
