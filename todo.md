# TODO

A list of open items. Each entry is one or two sentences and a path to the doc that holds the details.

## open

- **Live check that the layers agree.** client can verify sqlite and yrs match. exists but not used automatically. exposed to tester but not used there either.

- **Audit leftovers.** The priority shortlist is closed. Still open from that file: same-page `move_block` loads a fresh boss so the open page's doc never learns about the move, and the unflushed-typing window in `refresh_open_page_if_matches`. `docs/2026_10_31_cqrs_and_server_audit_findings.md`.

- **web_interface cleanup.** Messy structure, needs a pass.

- **Undo disabling a page.** Hidden pages have no way back.

- **DB needs one owner.** Owner+handle pattern from `docs/coding_style.md`.

- **Research known bugs from similar apps.** Strategy for finding the ones you don't already know about. `docs/todo_details.md`.

- **Migration tests need real rows.** Current tests only exercise empty tables.

- **headless pytests broken (i think that's the right word? the one where i cant see the tests being ran)

- **yrs might be using it's own frac stuff instead of the library. not sure if it's a wrapper or reimplementing logic

- **Parent page embedding.** A parent page's vec_embed should be the average of its own content and its child pages' embeddings: sum of child page vec_embeds plus the parent's own, divided by the number of pages that went into it.
