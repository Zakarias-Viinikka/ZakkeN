package z.zndroid

import org.json.JSONObject

object E2eNavBridge {
    @Volatile
    var openPage: ((String) -> Unit)? = null
    @Volatile
    var goBack: (() -> Unit)? = null
    @Volatile
    var navState: (() -> JSONObject)? = null

    fun attach(open: (String) -> Unit, back: () -> Unit, state: () -> JSONObject) {
        openPage = open
        goBack = back
        navState = state
    }

    fun detach() {
        openPage = null
        goBack = null
        navState = null
    }
}
