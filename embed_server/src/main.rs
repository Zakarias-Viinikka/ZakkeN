mod owner_of_embed_model;

use axum::{Router, body::Bytes, http::StatusCode, routing::post};
use owner_of_embed_model::EmbedCallerHandle;
use tower_http::cors::CorsLayer;

#[tokio::main]
async fn main() -> anyhow::Result<()> {
    let embed_caller_handle = owner_of_embed_model::spawn_task_and_get_handles()?;

    let app = Router::new()
        .route(
            "/embed",
            post(move |body: Bytes| handle_embed(embed_caller_handle.clone(), body)),
        )
        .layer(CorsLayer::permissive());

    let listener = tokio::net::TcpListener::bind("0.0.0.0:49731").await?;
    println!("[embed_server] listening on :49731");
    axum::serve(listener, app).await?;
    Ok(())
}

async fn handle_embed(
    embed_caller_handle: EmbedCallerHandle,
    body: Bytes,
) -> Result<Bytes, (StatusCode, String)> {
    let blocks: Vec<String> = serde_json::from_slice(&body)
        .map_err(|e| (StatusCode::BAD_REQUEST, format!("bad json: {e}")))?;

    if blocks.is_empty() {
        return Err((StatusCode::BAD_REQUEST, "empty block list".into()));
    }

    let vec = embed_caller_handle
        .embed(blocks.join("\n"))
        .await
        .map_err(|e| (StatusCode::INTERNAL_SERVER_ERROR, format!("{e:#}")))?;

    let blob: Vec<u8> = vec.iter().flat_map(|f| f.to_le_bytes()).collect();
    Ok(Bytes::from(blob))
}