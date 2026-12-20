# MainPages/special_menu - file guide
Checked 2026-12-20.

The special menu: a small overlay opened by a marker, typeahead for `[[...]]` links and keyword commands.

- core.kt: SpecialMenu composable and keyword table (e.g. "delete group", "new page"), routes to the sub-screens. Entry point.
- LinkToExistingPage.kt: title search and selection for `[[...]]`, returns TitleMatch.
- LinkToNewPage.kt: the "new page" keyword screen. Returns the new title; ViewPage creates a non-main-menu page and inserts the link.
- MarkerCmp.kt: MarkerWidget, MarkerMenu (Group button) and menu buttons.
- internally_shared.kt: TitleMatch and MarkerMenuHandles shared by the above.

Entry points: core.kt (SpecialMenu), MarkerCmp.kt (MarkerMenu).
