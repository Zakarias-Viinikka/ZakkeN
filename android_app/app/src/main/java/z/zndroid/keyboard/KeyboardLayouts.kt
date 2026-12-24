package z.zndroid.keyboard

enum class Language(val code: String) {
    English("EN"),
    Swedish("SV"),
}

internal enum class Page { Letters, Symbols, MoreSymbols }

internal enum class Action { Shift, Backspace, Enter, Space, Language, Letters, Symbols, MoreSymbols }

/** Widths are relative to the other keys in the same row. */
internal sealed interface KeyDef {
    val width: Float

    data class Typed(
        val text: String,
        override val width: Float = 1f,
        /** Long-press choices, the default one first. */
        val popup: List<String> = emptyList(),
    ) : KeyDef

    data class Special(val action: Action, override val width: Float) : KeyDef
    data class Gap(override val width: Float) : KeyDef
}

private val popups = mapOf(
    "q" to "1", "w" to "2", "e" to "3éèêë", "r" to "4", "t" to "5",
    "y" to "6ýÿ", "u" to "7üúùû", "i" to "8íìîï", "o" to "9óòôõöø", "p" to "0",
    "a" to "àáâãäåæ", "s" to "ßśš", "d" to "ð", "l" to "ł",
    "z" to "žźż", "c" to "çćč", "n" to "ñń",
    "." to "?!,:;'\"-",
)

private fun typedKey(text: String) =
    KeyDef.Typed(text, popup = popups[text].orEmpty().map { it.toString() })

private fun typed(chars: String): List<KeyDef> = chars.map { typedKey(it.toString()) }

private fun thirdRow(left: Action, chars: String, sideWidth: Float = 1.5f): List<KeyDef> =
    listOf(KeyDef.Special(left, sideWidth)) + typed(chars) +
        KeyDef.Special(Action.Backspace, sideWidth)

private fun symbolBottomRow(page: Action, before: String, after: String): List<KeyDef> = listOf(
    KeyDef.Special(page, 1.5f),
    typedKey(before),
    KeyDef.Special(Action.Space, 5f),
    typedKey(after),
    KeyDef.Special(Action.Enter, 1.5f),
)

private val letterBottomRow: List<KeyDef> = listOf(
    KeyDef.Special(Action.Symbols, 1.5f),
    typedKey(","),
    KeyDef.Special(Action.Language, 1f),
    KeyDef.Special(Action.Space, 4f),
    typedKey("."),
    KeyDef.Special(Action.Enter, 1.5f),
)

private val englishRows = listOf(
    typed("qwertyuiop"),
    listOf(KeyDef.Gap(0.5f)) + typed("asdfghjkl") + KeyDef.Gap(0.5f),
    thirdRow(Action.Shift, "zxcvbnm"),
)

private val swedishRows = listOf(
    typed("qwertyuiopå"),
    typed("asdfghjklöä"),
    thirdRow(Action.Shift, "zxcvbnm", sideWidth = 2f),
)

private val symbolRows = listOf(
    typed("1234567890"),
    typed("@#\$_&-+()/"),
    thirdRow(Action.MoreSymbols, "*\"':;!?"),
    symbolBottomRow(Action.Letters, ",", "."),
)

private val moreSymbolRows = listOf(
    typed("~`|•√π÷×¶∆"),
    typed("£¢€¥^°={}\\"),
    thirdRow(Action.Symbols, "%©®™✓[]"),
    symbolBottomRow(Action.Letters, "<", ">"),
)

/** With one language the space bar takes the language key's room. */
private fun List<KeyDef>.withoutLanguageKey(): List<KeyDef> = mapNotNull { key ->
    when {
        key !is KeyDef.Special -> key
        key.action == Action.Language -> null
        key.action == Action.Space -> key.copy(width = key.width + 1f)
        else -> key
    }
}

internal fun rowsFor(page: Page, language: Language, canSwitch: Boolean): List<List<KeyDef>> = when (page) {
    Page.Letters -> {
        val letters = when (language) {
            Language.English -> englishRows
            Language.Swedish -> swedishRows
        }
        val bottom = if (canSwitch) letterBottomRow else letterBottomRow.withoutLanguageKey()
        letters + listOf(bottom)
    }
    Page.Symbols -> symbolRows
    Page.MoreSymbols -> moreSymbolRows
}