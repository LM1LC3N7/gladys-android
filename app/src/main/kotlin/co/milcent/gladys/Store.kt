package co.milcent.gladys

import android.content.Context
import java.io.File

/** What the app keeps on the phone: the answers of the first launch and the last page seen. */
class Store(context: Context) {
    private val prefs = context.getSharedPreferences("gladys", Context.MODE_PRIVATE)

    /** The last page seen, as a small JPEG: shown at once on the next launch. */
    val snapshotFile = File(context.cacheDir, "last_page.jpg")

    /** The answers of the first launch, or null before they are given. */
    fun load(): Config? {
        if (!prefs.getBoolean(KEY_DONE, false)) return null
        return Config(prefs.getString(KEY_LOCAL, null), prefs.getBoolean(KEY_PLUS, false)).takeIf { it.usable }
    }

    fun save(config: Config) {
        prefs
            .edit()
            .putString(KEY_LOCAL, config.localOrigin)
            .putBoolean(KEY_PLUS, config.hasPlus)
            .putBoolean(KEY_DONE, true)
            .apply()
    }

    /** Path of the last page seen ("/dashboard/2"), reopened on the next launch. */
    var lastPage: String
        get() = prefs.getString(KEY_PAGE, null) ?: "/"
        set(value) = prefs.edit().putString(KEY_PAGE, value).apply()

    /** Whether a session was seen on [target]: the user logged in there once. */
    fun hasSession(target: Target): Boolean = prefs.getBoolean(KEY_SESSION + target.name, false)

    fun markSession(target: Target) = prefs.edit().putBoolean(KEY_SESSION + target.name, true).apply()

    /** The second login (Gladys Plus after home) was done or put off: never asked again. */
    var pairingDone: Boolean
        get() = prefs.getBoolean(KEY_PAIRING_DONE, false)
        set(value) = prefs.edit().putBoolean(KEY_PAIRING_DONE, value).apply()

    private companion object {
        const val KEY_SESSION = "session_"
        const val KEY_PAIRING_DONE = "pairing_done"
        const val KEY_DONE = "setup_done"
        const val KEY_LOCAL = "local_origin"
        const val KEY_PLUS = "has_plus"
        const val KEY_PAGE = "last_page"
    }
}
