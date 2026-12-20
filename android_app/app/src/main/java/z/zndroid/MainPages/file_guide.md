# MainPages - file guide
Checked 2026-12-20.

Screens outside the page editor. Each file is one screen or one reusable piece of the nav list.

- NavPage.kt: the home screen. Main-menu page list, new page dialog, lonewolf banner, cog to Settings. Entry to everything.
- NavRow.kt: one row of NavPage: title (tap opens, long-press opens the edit-page menu), eye button (hide = disablePage with drop animation). No pen.
- EditPageMenu.kt: the edit-page dialog (web's EditTitleMenu): title field (calls editTitle on input), Remove from menu, Delete page, Cancel.
- NewPagePopup.kt: the "New Page" dialog.
- SettingsPage.kt: the settings screen and CogButton, with the developer rows in debug builds.
- RecoveryPage.kt: sync recovery screen (server wins, wipe self, debug wipe server).
- ImportExportPage.kt: export and import of the database zip.
- DisabledPagesPage.kt: dev-only list of disabled pages with enable buttons.
- ViewPage/ is the page editor, special_menu/ the special menu, each with its own file_guide.md.

Entry points: NavPage.kt (start), SettingsPage.kt.
