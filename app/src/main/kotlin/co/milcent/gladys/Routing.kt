package co.milcent.gladys

import java.net.URI
import java.net.URISyntaxException

/** Where Gladys is opened from. */
enum class Target { LOCAL, PLUS, UNREACHABLE }

/**
 * The answers of the first launch, which never change afterwards.
 *
 * @property localOrigin origin of the Gladys at home (`http://gladys.lan`), or null without one.
 * @property hasPlus whether the user is subscribed to Gladys Plus.
 */
data class Config(val localOrigin: String?, val hasPlus: Boolean) {
    /** A configuration that can open Gladys somewhere. */
    val usable: Boolean get() = localOrigin != null || hasPlus

    /** The origin to load for [target], or null for [Target.UNREACHABLE]. */
    fun originOf(target: Target): String? =
        when (target) {
            Target.LOCAL -> localOrigin
            Target.PLUS -> PLUS_ORIGIN
            Target.UNREACHABLE -> null
        }

    /** The target once the Gladys at home answered ([localAnswers]) or not. */
    fun decide(localAnswers: Boolean): Target =
        when {
            localOrigin != null && localAnswers -> Target.LOCAL
            hasPlus -> Target.PLUS
            else -> Target.UNREACHABLE
        }

    /**
     * Whether to open Gladys Plus right after a session appeared on [target], so that the
     * user logs in there too while at it: the two accounts differ, and being asked for the
     * Gladys Plus one later, away from home, is a bad surprise. Only from home (Gladys at
     * home cannot be forced from away), once ([pairingDone]).
     */
    fun shouldPairPlus(target: Target, plusSession: Boolean, pairingDone: Boolean): Boolean =
        localOrigin != null && hasPlus && target == Target.LOCAL && !plusSession && !pairingDone

    companion object {
        const val PLUS_ORIGIN = "https://plus.gladysassistant.com"
        // The name GladysOS (the Raspberry Pi image of Gladys) announces on the network (mDNS).
        const val DEFAULT_LOCAL = "http://gladys.local"
    }
}

/** Pure helpers on URLs, kept away from android.net.Uri so that they run in JVM tests. */
object Urls {
    /**
     * The origin (`scheme://host[:port]`) of the address typed at the first launch, or null
     * when it is not one. A scheme is optional (`gladys.lan` means `http://gladys.lan`); a
     * path, a query, a fragment or credentials are refused: the Gladys interface lives at the
     * root of its server.
     */
    fun normalizeLocal(input: String): String? {
        val text = input.trim().trimEnd('/')
        if (text.isEmpty() || text.any { it.isWhitespace() }) return null
        val withScheme = if ("://" in text) text else "http://$text"
        val uri = parse(withScheme) ?: return null
        val path = uri.rawPath
        if (!path.isNullOrEmpty() || uri.rawQuery != null || uri.rawFragment != null) return null
        return originOf(uri)
    }

    /** The origin of [url], lower case and without a default port, or null. */
    fun originOf(url: String): String? = parse(url)?.let { originOf(it) }

    /**
     * The path of [url], to open the same page of Gladys on another origin: the
     * dashboard seen at home is the one shown through Gladys Plus. Query and fragment are
     * dropped (they may carry one-time tokens). "/" when there is no usable path.
     */
    fun pageOf(url: String?): String {
        val path = url?.let { parse(it) }?.rawPath
        return if (path == null || !path.startsWith("/") || path.startsWith("//")) "/" else path
    }

    /**
     * Whether [url] is a page of Gladys where the user logs in or creates an account, on
     * the Gladys at home as on Gladys Plus (routes of the Gladys front, front/src/components/app.jsx).
     */
    fun isAuthPage(url: String?): Boolean {
        val path = pageOf(url).trimEnd('/')
        return AUTH_PAGES.any { path == it || path.startsWith("$it/") }
    }

    /** Whether [url] is the login page itself (not the sign up nor the password pages). */
    fun isLoginPage(url: String?): Boolean = pageOf(url).trimEnd('/') == "/login"

    /**
     * Whether going back to [url] would leave the user on a page that only leads elsewhere:
     * the root (which sends to the dashboard or the login page) or an authentication page.
     * Back from the login page to "/" showed an empty dashboard without a session.
     */
    fun isEntryPage(url: String?): Boolean = pageOf(url) == "/" || isAuthPage(url)

    private val AUTH_PAGES =
        listOf(
            "/login",
            "/signup",
            "/signup-gateway",
            "/forgot-password",
            "/reset-password",
            "/confirm-email",
            "/link-gateway-user",
            "/locked",
            "/reset-two-factor",
            "/gateway-configure-two-factor",
        )

    private fun parse(url: String): URI? =
        try {
            URI(url)
        } catch (_: URISyntaxException) {
            null
        }

    private fun originOf(uri: URI): String? {
        val scheme = uri.scheme?.lowercase() ?: return null
        if (scheme != "http" && scheme != "https") return null
        if (uri.rawUserInfo != null) return null
        // null for an authority java.net.URI cannot read as a host (an underscore, ...)
        val host = uri.host?.lowercase() ?: return null
        val defaultPort = if (scheme == "http") 80 else 443
        return if (uri.port == -1 || uri.port == defaultPort) "$scheme://$host" else "$scheme://$host:${uri.port}"
    }
}

/** Timings of the app, in milliseconds. */
object Timing {
    /** Longest wait for the Gladys at home to answer before opening Gladys Plus. */
    const val PROBE_DEADLINE_MS = 1_500L

    /** Connect and read timeouts of that request, under the deadline. */
    const val PROBE_TIMEOUT_MS = 1_200

    /** A page that is not a login page, still shown this long after loading, has a session. */
    const val SESSION_STABLE_MS = 3_000L

    /** Two renderer crashes closer than this are a loop: the app waits for the user. */
    const val RENDER_CRASH_LOOP_MS = 60_000L

    /** A login still on the login page this long after it was sent was refused. */
    const val LOGIN_ANSWER_MS = 4_000L

    /** How long the "ready" message stays once both sessions exist. */
    const val READY_MESSAGE_MS = 5_000L

    /** A change of network is acted on once it has settled for this long. */
    const val NETWORK_DEBOUNCE_MS = 700L

    private const val RETRY_FIRST_MS = 2_000L
    private const val RETRY_MAX_MS = 30_000L

    /** Delay before the next try after [failures] failed loads in a row (1, 2, ...). */
    fun retryDelay(failures: Int): Long {
        val shift = (failures - 1).coerceIn(0, 4)
        return (RETRY_FIRST_MS shl shift).coerceAtMost(RETRY_MAX_MS)
    }
}

/** Whether [body] is the answer of `GET /api/v1/ping` of Gladys: `{"status":200}`. */
fun isPingAnswer(body: String): Boolean = body.filterNot { it.isWhitespace() }.contains("\"status\":200")
