# src/debug/java/z/zndroid - file guide
Checked 2026-12-20.

Debug-only code. Release has no-op stubs in src/release/java/z/zndroid for the E2e bridges.

- E2eReceiver.kt: the e2e command bus broadcast receiver (action z.zndroid.debug.E2E), writes JSON replies to files/e2e_out. Entry point for e2e. A thin dispatcher: tries e2ePageCommands / e2eNavCommands, e2eStateCommands / e2eKvCommands / e2eDevCommands, then its own e2eActionCommands (in e2e_actions/). Commands include client_state (with world_reset_count), conn_state, pages, blocks, run_steps, marker_action, toggle_group, delete_group_at_caret, group_state, run_dev_check. Names and reply shapes unchanged.
- E2eActionRunner.kt: run_steps only, plus the internal shared helpers awaitEditor, awaitJs, requireSession, TAG and timeouts.
- E2eCommandShared.kt: internal helpers success, failure, requireString, ready, readKv, writeKv.
- e2e_commands_for_pages.kt: e2ePageCommands, e2eNavCommands.
- e2e_commands_for_state.kt: e2eStateCommands, e2eKvCommands, e2eDevCommands.
- E2eNavBridge.kt: debug bridge so the bus can open a page and go back. Wired from MainActivity.
- E2eSpecialMenuBridge.kt: records special-menu button boxes and the window root so press_menu_button can send a real touch. Wired from special_menu.
- TestLonewolfReceiver.kt: debug broadcast to enter lonewolf / stop sync.
- TestTransactionReceiver.kt: debug broadcast to open and hold a DB transaction across an Appium-era test run.
- TestNotificationReceiver.kt: posts a silent notification when an e2e run finishes.
- editor/E2eEditorRegistry.kt: blockId -> live WebView, filled by EditableBlock, used by focus_block.
- sync/owner_of_interacting_with_server/ServerUrlOverride.kt: reads the server_url_override file. Release returns null.

Entry points: E2eReceiver.kt (bus), E2eActionRunner.kt (steps).
