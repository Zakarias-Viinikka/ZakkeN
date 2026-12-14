# TODO details

Long-form prose for the items `todo.md` lists tersely. One section per item.

## Edits for already-deleted blocks

If a client sends a love letter for a block the server has already seen deleted, the edit currently gets dropped. Instead: hold it, and later surface it to the user as "we synced this edit but its block was gone, want to look?". Way down the line. Not started.

## Visual effect labs

A demo for "create a menu system for reversing a yrs action and displaying the change in the same way zapgui does", taking the zap egui project as the reference. Not started. The docs this used to point at are no longer in the tree.

Not started.

## Research known bugs from similar apps

Adjacent apps share the same fundamental problems: CRDT sync, offline editing, block-based editing, drag reorder, search, backlinks, import/export. Notion, Obsidian, Logseq, AnyType, Roam and the open-source CRDT projects all have public bug trackers and post-mortems. Research the bugs and complaints that are architecturally relevant, then write tests that reproduce the user action. If the test passes, the app handles it. If it fails, a real bug was found before a real user could hit it.

The goal is not coverage or fixing every bug. It is widening the categories of bug you know to look for. The audit list in `docs/2026_10_31_cqrs_and_server_audit_findings.md` holds the bugs you already know about; this is a strategy for finding the ones you do not.

Not started. The hard part is the filter: "what is relevant" is a function of how well you understand your own code.
