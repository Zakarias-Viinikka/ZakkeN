package z.zndroid.sync.owner_of_interacting_with_server

import android.util.Log
import java.io.File

// Debug-only. The e2e harness writes this file with
// `adb -s emulator-5554 shell run-as z.zndroid ...` before launch.
// The release source set has a stub that returns null.
private const val OVERRIDE_PATH = "/data/data/z.zndroid/files/server_url_override"

internal fun serverUrlOverride(): String? {
    val file = File(OVERRIDE_PATH)
    if (!file.exists()) return null
    // The file exists, so the harness wants it used. Failing loudly beats
    // silently falling back to the real dev server.
    val url = file.readText().trim()
    check(url.startsWith("ws://")) { "server_url_override must start with ws://, got '$url'" }
    Log.w("SyncCore", "using server url override: $url")
    return url
}
