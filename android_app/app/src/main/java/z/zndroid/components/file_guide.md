# components - file guide
Checked 2026-12-20.

Shared Compose widgets and the app shell.

- MainContainer.kt: the app shell. Owns the navigation state (NavPage, ViewPage, Settings, Dev Tools, Recovery, Import/Export, Disabled Pages) and the connection status bar.
- GlobalPopup.kt: the toast stack. GlobalPopupManager.show / showError, GlobalPopup() composable. Any failure path calls showError.

Entry points: MainContainer (used by MainActivity), GlobalPopupManager (used by actions, sync, ViewPage).
