# main_for_on_link_click - file guide
Checked 2026-12-20.

Mirror of web's main_for_on_link_click/*.rs. Each file handles one command found in `[[command|rest]]`.

- core.kt: mainOnLinkClick(command, rest, onOpenPage), the dispatcher. Entry point.
- page_nav.kt: PageNav, opens the page id after the `|`; also pageIdsInText.
- install_x.kt, install_y.kt, install_c.kt, install_all_things.kt: placeholder install commands (log and popup).
- on_link_click_error.kt: OnLinkClickError.
- mod.kt: package marker only.

Entry points: core.kt.
