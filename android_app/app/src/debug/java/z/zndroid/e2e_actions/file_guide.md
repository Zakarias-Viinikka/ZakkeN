# src/debug/java/z/zndroid/e2e_actions - file guide
Checked 2026-12-20.

Debug-only. The e2e command implementations that E2eActionRunner used to hold, split by command group. Callers are E2eReceiver (through its e2eActionCommands) and the e2e_commands_for_*.kt files. Shared helpers (requireSession, awaitEditor, awaitJs, timeouts) live on E2eActionRunner in the parent folder.

- E2eEditorCommands.kt: await_page_ready, await_block_text, editor_state, focus_block.
- E2eMarkerCommands.kt: place_marker, clear_markers, marker_action, marker_state, marker_decorations, wikilink_labels.
- E2eGroupCommands.kt: toggle_group, delete_group_at_caret, group_state.
- E2eTapAndMenuCommands.kt: tap, double_tap, press_menu_button, clipboard_text. Sends real touch events into the window.
