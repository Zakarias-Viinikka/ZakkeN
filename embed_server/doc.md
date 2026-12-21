## embed_server

Takes a JSON array of strings (blocks of a page), joins them with newlines, embeds the concatenation, returns the vector as raw bytes (little-endian f32 array).

- POST http://localhost:49731/embed
- body: JSON `Vec<String>`
- response: `Vec<u8>` (raw bytes, one f32 per 4 bytes)