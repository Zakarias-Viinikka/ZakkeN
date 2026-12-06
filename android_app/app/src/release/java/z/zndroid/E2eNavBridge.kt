package z.zndroid

import org.json.JSONObject

object E2eNavBridge {
    @Suppress("UNUSED_PARAMETER")
    fun attach(open: (String) -> Unit, back: () -> Unit, state: () -> JSONObject) {}
    fun detach() {}
    val openPage: ((String) -> Unit)? get() = null
    val goBack: (() -> Unit)? get() = null
    val navState: (() -> JSONObject)? get() = null
}
