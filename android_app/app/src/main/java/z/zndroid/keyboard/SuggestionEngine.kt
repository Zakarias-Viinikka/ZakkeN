package z.zndroid.keyboard

import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import kotlin.math.min

data class CurrentWord(
    val range: TextRange,
    val word: String,
)

fun TextFieldValue.findCurrentWord(): CurrentWord? {
    if (text.isEmpty()) return null
    if (!selection.collapsed) {
        val wordText = text.substring(selection.min, selection.max)
        return CurrentWord(range = selection, word = wordText)
    }
    val cursor = selection.start.coerceIn(0, text.length)

    var start = cursor
    while (start > 0 && isWordChar(text[start - 1])) {
        start--
    }

    var end = cursor
    while (end < text.length && isWordChar(text[end])) {
        end++
    }

    if (start >= end) return null
    val wordText = text.substring(start, end)
    return CurrentWord(range = TextRange(start, end), word = wordText)
}

private fun isWordChar(char: Char): Boolean = char.isLetterOrDigit() || char == '_'

class LocalSuggestionEngine(
    initialDictionary: Map<String, Int> = DEFAULT_DICTIONARY,
    initialBigrams: Map<String, List<String>> = DEFAULT_BIGRAMS,
) {
    private val dictionary = initialDictionary.toMutableMap()
    private val userDictionary = mutableMapOf<String, Int>()

    // Map of prevWord -> (nextWord -> frequency)
    private val bigrams = mutableMapOf<String, MutableMap<String, Int>>()

    init {
        initialBigrams.forEach { (prev, nextList) ->
            val nextMap = bigrams.getOrPut(prev.lowercase()) { mutableMapOf() }
            nextList.forEachIndexed { index, next ->
                nextMap[next.lowercase()] = (nextList.size - index) * 10
            }
        }
    }

    /** Learns a new word and optional transition from previous word. */
    fun learnWord(word: String, prevWord: String? = null) {
        val cleanWord = word.trim().lowercase()
        if (cleanWord.isEmpty() || !cleanWord.all { it.isLetterOrDigit() || it == '_' }) return

        userDictionary[cleanWord] = (userDictionary[cleanWord] ?: 0) + 1

        if (!prevWord.isNullOrBlank()) {
            val cleanPrev = prevWord.trim().lowercase()
            val nextMap = bigrams.getOrPut(cleanPrev) { mutableMapOf() }
            nextMap[cleanWord] = (nextMap[cleanWord] ?: 0) + 1
        }
    }

    /** Returns top 3 suggestions based on current field state. */
    fun getSuggestions(field: TextFieldValue, currentWord: CurrentWord?): List<String> {
        val text = field.text
        val cursor = field.selection.start.coerceIn(0, text.length)

        if (currentWord != null && currentWord.word.isNotEmpty()) {
            // Case 1: User is currently inside / typing a word -> Spell Correction & Prefix Completion
            return getWordCompletions(currentWord.word)
        } else {
            // Case 2: Cursor is at space / boundary -> Next Word Predictions
            val prevWord = getPreviousWord(text, cursor)
            return getNextWordPredictions(prevWord)
        }
    }

    private fun getWordCompletions(input: String): List<String> {
        val target = input.lowercase()
        val allWords = (dictionary.keys + userDictionary.keys).distinct()

        val scored = allWords.mapNotNull { candidate ->
            val candLower = candidate.lowercase()
            val score = scoreCandidate(target, candLower)
            if (score > 0) Pair(candidate, score) else null
        }

        val top = scored.sortedByDescending { it.second }
            .map { it.first }
            .distinct()
            .take(3)

        if (top.size < 3) {
            val fallback = listOf(input, input.replaceFirstChar { it.uppercase() }, input + "s")
            return (top + fallback).distinct().take(3)
        }

        return top
    }

    private fun scoreCandidate(target: String, candidate: String): Int {
        val freq = (dictionary[candidate] ?: 0) + (userDictionary[candidate] ?: 0) * 10
        if (candidate == target) return 1000 + freq
        if (candidate.startsWith(target)) return 500 + (100 - (candidate.length - target.length)) + freq

        val dist = levenshteinDistance(target, candidate)
        if (dist == 1) return 200 + freq
        if (dist == 2 && target.length > 3) return 100 + freq

        return 0
    }

    private fun getNextWordPredictions(prevWord: String?): List<String> {
        if (!prevWord.isNullOrBlank()) {
            val cleanPrev = prevWord.lowercase()
            val predictions = bigrams[cleanPrev]
            if (!predictions.isNullOrEmpty()) {
                val sorted = predictions.entries.sortedByDescending { it.value }
                    .map { it.key }
                    .take(3)
                if (sorted.isNotEmpty()) return sorted
            }
        }
        return listOf("the", "to", "I")
    }

    fun getPreviousWord(text: String, cursor: Int): String? {
        if (cursor == 0 || text.isEmpty()) return null
        var end = cursor - 1
        while (end >= 0 && text[end].isWhitespace()) {
            end--
        }
        if (end < 0) return null
        var start = end
        while (start > 0 && !text[start - 1].isWhitespace()) {
            start--
        }
        val word = text.substring(start, end + 1).filter { it.isLetterOrDigit() || it == '_' }
        return word.ifEmpty { null }
    }

    private fun levenshteinDistance(s1: String, s2: String): Int {
        val dp = IntArray(s2.length + 1) { it }
        for (i in 1..s1.length) {
            var prev = dp[0]
            dp[0] = i
            for (j in 1..s2.length) {
                val temp = dp[j]
                val cost = if (s1[i - 1] == s2[j - 1]) 0 else 1
                dp[j] = min(min(dp[j] + 1, dp[j - 1] + 1), prev + cost)
                prev = temp
            }
        }
        return dp[s2.length]
    }

    companion object {
        private val DEFAULT_DICTIONARY = mapOf(
            "the" to 100, "be" to 90, "to" to 85, "of" to 80, "and" to 75,
            "a" to 70, "in" to 65, "that" to 60, "have" to 55, "I" to 50,
            "it" to 48, "for" to 46, "not" to 44, "on" to 42, "with" to 40,
            "he" to 38, "as" to 36, "you" to 34, "do" to 32, "at" to 30,
            "hello" to 50, "help" to 45, "here" to 40, "hero" to 35, "held" to 30,
            "thanks" to 40, "thank" to 42, "great" to 35, "good" to 45, "awesome" to 30,
            "custom" to 35, "keyboard" to 40, "spike" to 30, "action" to 25, "word" to 35,
        )

        private val DEFAULT_BIGRAMS = mapOf(
            "how" to listOf("are", "is", "do"),
            "thank" to listOf("you", "so", "very"),
            "thanks" to listOf("a", "for", "again"),
            "good" to listOf("morning", "day", "night"),
            "custom" to listOf("keyboard", "layout", "action"),
            "I" to listOf("am", "have", "will", "would"),
            "you" to listOf("are", "can", "have"),
        )
    }
}
