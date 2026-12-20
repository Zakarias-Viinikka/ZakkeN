package z.zndroid.markdown_conversion

import android.util.Log
import org.json.JSONObject

/**
 * One piece of raw browser input, parsed from the "cm_input" CustomEvent.
 * Mirror of `RawInput` in cm.rs.
 *
 * `editor_reported_text` is a report FROM the editor: a soft keyboard committed
 * a word and the text is already there. It is not a request to insert anything.
 */
sealed class RawInput {
    data class TypedText(val editorId: String, val text: String) : RawInput()

    data class KeyPress(
        val editorId: String,
        val key: String,
        val shift: Boolean,
        val ctrl: Boolean,
        val alt: Boolean,
        val meta: Boolean,
    ) : RawInput()

    data class PointerDown(val editorId: String) : RawInput()

    data class EditorReportedText(
        val editorId: String,
        val text: String,
        val caret: Int,
    ) : RawInput()
}

/** The editor id the item physically happened in. */
fun rawEditorId(raw: RawInput): String = when (raw) {
    is RawInput.TypedText -> raw.editorId
    is RawInput.KeyPress -> raw.editorId
    is RawInput.PointerDown -> raw.editorId
    is RawInput.EditorReportedText -> raw.editorId
}

/**
 * Parses one `cm_input` detail JSON. Returns null for an unknown kind, and logs
 * it: `editor.js` and this function must not silently disagree about the item
 * set.
 */
fun parseRawInput(detailJson: String): RawInput? {
    val obj = runCatching { JSONObject(detailJson) }.getOrNull()
    if (obj == null) {
        Log.e(
            TAG,
            "err_msg=unparsable cm_input: $detailJson, method=parseRawInput, " +
                "file=markdown_conversion/cm_raw_input_parsed_from_the_bridge.kt",
        )
        return null
    }
    val id = obj.optString("id")
    if (id.isEmpty()) {
        Log.e(
            TAG,
            "err_msg=cm_input without an id: $detailJson, method=parseRawInput, " +
                "file=markdown_conversion/cm_raw_input_parsed_from_the_bridge.kt",
        )
        return null
    }
    return when (val kind = obj.optString("kind")) {
        "typed_text" -> RawInput.TypedText(id, obj.optString("text"))
        "key_press" -> RawInput.KeyPress(
            editorId = id,
            key = obj.optString("key"),
            shift = obj.optBoolean("shift", false),
            ctrl = obj.optBoolean("ctrl", false),
            alt = obj.optBoolean("alt", false),
            meta = obj.optBoolean("meta", false),
        )
        "pointer_down" -> RawInput.PointerDown(id)
        "editor_reported_text" -> RawInput.EditorReportedText(
            editorId = id,
            text = obj.optString("text"),
            caret = obj.optInt("caret", 0),
        )
        else -> {
            Log.e(
                TAG,
                "err_msg=cm_input of unknown kind $kind: $detailJson, " +
                    "method=parseRawInput, file=markdown_conversion/cm_raw_input_parsed_from_the_bridge.kt",
            )
            null
        }
    }
}
