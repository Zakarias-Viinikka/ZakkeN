# Read this first

ZakkeN is an offline-first Notion-style notes app for personal use, on
Android and the web. Pages hold blocks; a block is text plus metadata.
Every page's state is a yrs CRDT document and the sqlite mirror is a
queryable shadow of it, not the truth. Edits travel between clients and
server as love letters.

Project root: /home/zakke/ProgStuff/ZakkeN

The crates that matter are yrs, smart_frac_index, love_letter,
text_diff, client_table_blueprints, drift_guard_and_ops,
cqrs_state_synchronization (the web client), zakken_server,
web_diff_viewer and android_app. Two things outside the repo are
depended on by absolute path: ~/ProgStuff/z_db and (for reference only)
~/ProgStuff/rust_practice.

## Where to look

docs/ holds the topic docs. Read the one that matches the work; each
says at its top how old it is, so you know how much to trust it.

Working on | Read
Big picture, where code lives, what each crate owns | docs/architecture.md
The server: workspace layout, protocol, delivery, drift, reconcile, export | docs/server.md
Sync, drift versions, gating, lonewolf, reconnect, reconcile flow | docs/sync_and_drift.md
The web client: crate split, db layer, batcher, page load, server link | docs/web_client.md
The block editor: drag container, CodeMirror, caret, keys, special menu, links | docs/editor.md
Fast typing corrupted block text on both clients (fixed 2026-12-01, what it was) | docs/typing_corruption.md
Leptos signal, For and mutex traps | docs/leptos_traps.md
Android | docs/android.md
On-device embeddings and semantic search (Android) | android_app/docs/vec_embed_android.md
Driving the Android editor from an e2e test (debug command bus, step runner) | android_app/docs/E2E_ACTION_SYSTEM.md
Build commands, cargo gotchas, committed artifacts | docs/build_and_environment.md
Known bugs and gaps | docs/known_issues.md
The full audit | docs/2026_10_31_cqrs_and_server_audit_findings.md
Linking to another page from inside a note | docs/guide_for_implementing_link_to_another_page.md

Design docs for work that is not finished, each kept for the detail
that is too long for a todo entry: docs/backlinks.md,
docs/cache_and_preload.md, docs/import_export_plan.md,
docs/android_special_menu.md,
docs/combining_connecting_template_with_cqrs_and_server.md,
android_app/docs/in_app_keyboard.md.

todo.md at the root is the live task list.

## Things worth knowing before you touch anything

The repo root is not one cargo workspace. Each folder is its own, tied
to the others by absolute path dependencies, so renaming or moving a
folder breaks builds silently until something is compiled.

Never merge across yrs lineages. A doc rebuilt from plain text is a new
lineage even when it looks identical, and updates from one lineage do
not merge into another. When two sides must agree, one side takes the
other's blob or builds edits on top of it. The reasoning is in
docs/sync_and_drift.md.

The server is the only side that can be trusted to gate: the client's
claim of its drift version rides on every request and the server refuses
a mismatch. Details in docs/server.md.

These docs were assembled from older ones on 2026-11-29 and were not
re-checked against the code. Where a doc and the code disagree, the code
is right and the doc should be corrected.

## Rules for whoever maintains these docs

Each fact lives in one doc. Link to it instead of repeating it. A new
subject gets its own doc and a row in the table above.

Every doc starts with the date it was last checked against the code, so
a reader can judge staleness. Bump it when you check.

todo.md is the human's list. Tick items, do not add, remove or reword
them unless asked.

Do not record a running log of sessions. Write what is true now, in the
doc that owns it.
