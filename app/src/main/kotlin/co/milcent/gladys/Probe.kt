package co.milcent.gladys

import android.net.Network
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL

/** Whether the Gladys at home answers, with one small request. */
object Probe {
    private const val MAX_BODY_BYTES = 256

    /**
     * Asks `GET /api/v1/ping` of [origin] (an open route of Gladys) on [network].
     * Blocking: call it off the main thread. Redirects are not followed, so a captive
     * portal or a router page answering for `gladys.lan` is not taken for Gladys.
     */
    fun gladysAnswers(origin: String, network: Network?): Boolean {
        val url = URL("$origin/api/v1/ping")
        val connection =
            try {
                (network?.openConnection(url) ?: url.openConnection()) as HttpURLConnection
            } catch (_: IOException) {
                return false
            }
        return try {
            connection.connectTimeout = Timing.PROBE_TIMEOUT_MS
            connection.readTimeout = Timing.PROBE_TIMEOUT_MS
            connection.instanceFollowRedirects = false
            connection.useCaches = false
            connection.setRequestProperty("Accept", "application/json")
            connection.responseCode == HttpURLConnection.HTTP_OK &&
                isPingAnswer(connection.inputStream.use { readHead(it) })
        } catch (_: IOException) {
            false
        } finally {
            connection.disconnect()
        }
    }

    private fun readHead(input: InputStream): String {
        val buffer = ByteArray(MAX_BODY_BYTES)
        var length = 0
        while (length < buffer.size) {
            val read = input.read(buffer, length, buffer.size - length)
            if (read < 0) break
            length += read
        }
        return String(buffer, 0, length, Charsets.UTF_8)
    }
}
