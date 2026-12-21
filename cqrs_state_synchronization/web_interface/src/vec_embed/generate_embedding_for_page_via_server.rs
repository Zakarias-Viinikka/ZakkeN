use gloo_net::http::Request;

const EMBED_SERVER_URL: &str = "http://localhost:49731/embed";

/// POSTs the page's block texts as a JSON array to the embed server and returns
/// the raw embedding bytes (little-endian f32s).
pub async fn generate_embedding_for_page_via_server(
    block_texts: &[String],
) -> Result<Vec<u8>, String> {
    let request = Request::post(EMBED_SERVER_URL)
        .json(block_texts)
        .map_err(|e| format!("build request: {e}"))?;
    let response = request.send().await.map_err(|e| format!("send: {e}"))?;
    if !response.ok() {
        return Err(format!("server answered {}", response.status()));
    }
    response
        .binary()
        .await
        .map_err(|e| format!("read body: {e}"))
}
