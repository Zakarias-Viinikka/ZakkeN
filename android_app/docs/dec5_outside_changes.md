What changed for you

Choosing "new page" in the Ctrl+E menu now creates a regular page with the title you typed and inserts a link to it at your caret.
Page links show the page's title instead of "PageNav", both on load and right after you insert one, with no refresh needed.
Links inserted from the [[ autocomplete now open their page when clicked, where before they were an unknown command.
Renaming a page updates its links' labels the next time the page loads.

What changed in the code

Regular pages now have their own creation operation next to the main-menu one.
There's a new database read that returns titles for a given set of page ids.
Finding page ids inside block text now lives with the page-link code.
Each block editor looks up and applies its own link titles, so the container and block wrapper don't deal with titles.
The JS link widget takes its label from the titles it's given for page links and falls back to the command name otherwise.
A single script at the top of the project folder now rebuilds the web editor bundle.
---
Paths are relative to /home/zakke/ProgStuff/ZakkeN/cqrs_state_synchronization/web_interface/ unless noted.

Edited

src/db/ui_ops/pages.rs
src/db/ui_ops/mod.rs
src/bbox_drag_reorder_container/drag_reorder_container.rs
markdown_js/src/decorations.js
markdown_js/src/wikilink_complete.js
src/db/reads_wrapper/search.rs
src/markdown_conversion/main_for_on_link_click/page_nav.rs
src/markdown_conversion/markdown_conversion.rs
src/markdown_conversion/cm.rs (cleanup chain, if you ran it)

Created

/home/zakke/ProgStuff/ZakkeN/build_web_js.sh

Rebuilt

markdown_web_output/cm_bridge.js
---
import export finished on web side:

What changed for you
- Export files now record whether each page belongs on the main menu, so a round trip can keep that.
- Import no longer asks you to type a path: the page lists the export zips found in the server's Downloads folder and you pick one.
- Exporting makes the new zip show up in that list straight away, without a reload.
- A new dev-sidebar button wipes the server and uploads this client's whole dataset, hidden pages included.
- That button shows a confirmation and reloads two seconds later.
- The server upgrades its own database layout on startup instead of only creating missing tables, so a database from an older build no longer fails to record pages.
- The connection indicator turns green when connected instead of staying grey.
- The connection colours follow your rule: purple for lonewolf, blue for lonewolf and offline.

What changed in the code
- The server has a versioned schema migration path, and the per-table create helpers it replaced are deleted.
- Import/export gained a folder-listing request that, like the other import calls, skips the drift check.
- The web client has a matching command for that request, sent through the existing router path.
- The adopt-me action lives with the other developer actions, and its wipe step sits with the reconcile calls.
- The tester can fire adopt-me as a window event, like the other scripted actions.
- The e2e harness now runs the server against its own home folder, and gained support modules for menu actions and the import/export page plus two new test folders.
- The import/export plan doc was rewritten to match what the code actually does.