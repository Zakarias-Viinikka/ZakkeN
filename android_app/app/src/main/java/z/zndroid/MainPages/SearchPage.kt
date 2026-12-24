package z.zndroid.MainPages

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.IconButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import z.zndroid.components.GlobalPopupManager
import z.zndroid.db.reads.searchBlocks
import z.zndroid.embed.SemanticSearchHit
import z.zndroid.embed.semanticSearch
import z.zndroid.ui.theme.LocalFeelColors

/**
 * Search screen, opened by the search button on NavPage. Android port of web's
 * leptos_components/search_bar.rs: a direct (fts5) field and a semantic field
 * side by side, a threshold slider (0..0.5, default 0.05), and one result
 * list: direct hits first, then semantic hits at or above the threshold,
 * skipping pages already shown as a direct hit. Direct hits show the matching
 * block text; semantic hits show their score.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchPage(
    onBack: () -> Unit,
    onOpenPage: (String) -> Unit,
) {
    val colors = LocalFeelColors.current
    var directQuery by remember { mutableStateOf("") }
    var semanticQuery by remember { mutableStateOf("") }
    var threshold by remember { mutableFloatStateOf(0.05f) }
    var directResults by remember { mutableStateOf<List<DirectHit>>(emptyList()) }
    var semanticResults by remember { mutableStateOf<List<SemanticSearchHit>>(emptyList()) }
    var directToken by remember { mutableStateOf(0) }
    var semanticToken by remember { mutableStateOf(0) }

    LaunchedEffect(directQuery) {
        val mine = ++directToken
        if (directQuery.trim().isEmpty()) {
            directResults = emptyList()
            return@LaunchedEffect
        }
        val hits = searchBlocks(directQuery).getOrElse { e ->
            GlobalPopupManager.showError("search_blocks failed: ${e.message}")
            return@LaunchedEffect
        }
        if (directToken != mine) return@LaunchedEffect
        val titles = z.zndroid.db.reads.getTitlesForPageIds(hits.map { it.pageId }.distinct())
            .getOrElse { e ->
                GlobalPopupManager.showError("get_titles_for_page_ids failed: ${e.message}")
                return@LaunchedEffect
            }
        if (directToken != mine) return@LaunchedEffect
        directResults = hits.map { hit ->
            DirectHit(
                pageId = hit.pageId,
                title = titles[hit.pageId] ?: hit.pageId,
                content = hit.content,
            )
        }
    }

    LaunchedEffect(semanticQuery) {
        val mine = ++semanticToken
        if (semanticQuery.trim().isEmpty()) {
            semanticResults = emptyList()
            return@LaunchedEffect
        }
        val hits = semanticSearch(semanticQuery).getOrElse { e ->
            GlobalPopupManager.showError("semantic_search failed: ${e.message}")
            return@LaunchedEffect
        }
        if (semanticToken != mine) return@LaunchedEffect
        semanticResults = hits
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Search") },
                navigationIcon = { IconButton(onClick = onBack) { Text("←") } },
            )
        }
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .padding(innerPadding)
                .fillMaxSize()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SearchSectionLabel("direct match")
            SearchField("Type to search", directQuery, { directQuery = it }, colors)
            SearchSectionLabel("semantic match")
            SearchField("Type to search", semanticQuery, { semanticQuery = it }, colors)
            Row(
                verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                BasicText(
                    "%.2f".format(threshold),
                    style = TextStyle(color = colors.fgFaint, fontSize = 12.sp),
                )
                Slider(
                    value = threshold,
                    onValueChange = { threshold = it },
                    valueRange = 0f..0.5f,
                    modifier = Modifier.weight(1f),
                )
            }
            val combined = combinedResults(directResults, semanticResults, threshold)
            LazyColumn(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                items(combined, key = { it.pageId + "|" + (it.text ?: "") }) { hit ->
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(6.dp))
                            .background(colors.surface2)
                            .border(1.dp, colors.border, RoundedCornerShape(6.dp))
                            .clickable { onOpenPage(hit.pageId) }
                            .padding(horizontal = 10.dp, vertical = 8.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp),
                    ) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            hit.score?.let { s ->
                                BasicText(
                                    "%.2f".format(s),
                                    style = TextStyle(color = colors.fgFaint, fontSize = 11.sp),
                                )
                            }
                            BasicText(
                                hit.title,
                                style = TextStyle(
                                    color = colors.fg,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                ),
                            )
                        }
                        hit.text?.let { t ->
                            BasicText(
                                t,
                                style = TextStyle(color = colors.fgDim, fontSize = 13.sp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchSectionLabel(text: String, modifier: Modifier = Modifier) {
    val c = LocalFeelColors.current
    BasicText(
        text.uppercase(),
        modifier,
        style = TextStyle(
            color = c.fgFaint,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 1.32.sp,
        ),
    )
}

@Composable
private fun SearchField(
    placeholder: String,
    value: String,
    onValueChange: (String) -> Unit,
    colors: z.zndroid.ui.theme.FeelColors,
) {
    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(6.dp))
            .background(colors.surface2)
            .border(1.dp, colors.border, RoundedCornerShape(6.dp))
            .padding(10.dp),
        textStyle = TextStyle(fontSize = 15.sp, color = colors.fg),
        singleLine = true,
        decorationBox = { inner ->
            if (value.isEmpty()) {
                BasicText(placeholder, style = TextStyle(fontSize = 15.sp, color = colors.fgFaint))
            }
            inner()
        },
    )
}

private data class DirectHit(
    val pageId: String,
    val title: String,
    val content: String,
)

private data class CombinedResult(
    val pageId: String,
    val title: String,
    val text: String?,
    val score: Float?,
)

/**
 * Direct hits first, then semantic hits at or above the threshold, skipping
 * pages already shown as a direct hit. Every result with a semantic score
 * shows it, direct ones included (if the score is >= 0, like web).
 */
private fun combinedResults(
    direct: List<DirectHit>,
    semantic: List<SemanticSearchHit>,
    threshold: Float,
): List<CombinedResult> {
    val semanticScores = semantic.associate { it.pageId to it.score }
    val seen = HashSet<String>()
    val combined = ArrayList<CombinedResult>()
    for (hit in direct) {
        seen.add(hit.pageId)
        val score = semanticScores[hit.pageId]?.takeIf { it >= 0.0f }
        combined.add(
            CombinedResult(
                pageId = hit.pageId,
                title = hit.title,
                text = if (hit.content == hit.title) null else hit.content,
                score = score,
            )
        )
    }
    for (hit in semantic) {
        if (hit.score < threshold || seen.contains(hit.pageId)) continue
        combined.add(
            CombinedResult(
                pageId = hit.pageId,
                title = hit.title,
                text = null,
                score = hit.score,
            )
        )
    }
    return combined
}
