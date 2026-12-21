pub mod generate_embedding_for_page_via_server;
pub mod recalc;
pub mod semantic_search;
pub mod task;

pub use recalc::recalc_all_pages;
pub use semantic_search::{SemanticSearchHit, semantic_search};
pub use task::spawn_task_to_recalc_vec_embeddings_every_minute;
