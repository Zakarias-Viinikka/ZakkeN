package z.zndroid.markdown_conversion.main_for_on_link_click

//! Command [[PageNav|page id]]: open that page. `rest` is the page id.
//! The navigation callback is supplied by the view (ViewPage wires onOpenPage
//! through EditableBlock). No global router.

fun runPageNav(rest: String, onOpenPage: (String) -> Unit): Result<Unit> {
    val pageId = rest.trim()
    if (pageId.isEmpty()) {
        return Result.failure(
            OnLinkClickError(
                errMsg = "PageNav needs a page id after the |, got nothing",
                method = "run_page_nav",
                filepath = "main_for_on_link_click/page_nav.kt",
            )
        )
    }
    onOpenPage(pageId)
    return Result.success(Unit)
}

private const val PAGE_NAV_PREFIX = "[[PageNav|"

/** The page ids of every `[[PageNav|id]]` link in [text], in order, without duplicates. */
fun pageIdsInText(text: String): List<String> {
    val ids = ArrayList<String>()
    var rest = text
    while (true) {
        val start = rest.indexOf(PAGE_NAV_PREFIX)
        if (start < 0) break
        val after = rest.substring(start + PAGE_NAV_PREFIX.length)
        val end = after.indexOf("]]")
        if (end < 0) break
        val id = after.substring(0, end).trim()
        if (id.isEmpty() || id.contains('\n')) {
            rest = after
            continue
        }
        if (ids.none { it == id }) ids.add(id)
        rest = after.substring(end + 2)
    }
    return ids
}
