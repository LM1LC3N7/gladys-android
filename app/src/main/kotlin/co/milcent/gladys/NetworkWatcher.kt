package co.milcent.gladys

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper

/**
 * Tells when the network of the phone changes, only while the app is on screen
 * ([start] in onStart, [stop] in onStop): nothing runs in the background, no
 * battery used when the app is closed.
 */
class NetworkWatcher(context: Context, private val onChange: () -> Unit) {
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    private val handler = Handler(Looper.getMainLooper())
    private var registered = false
    private var lastKey: String? = null

    // Only a change of network or of its transports counts: the capabilities also change
    // with the Wi-Fi signal strength, many times a minute.
    private val notify =
        Runnable {
            val key = currentKey()
            if (key != lastKey) {
                lastKey = key
                onChange()
            }
        }

    private val callback =
        object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) = settle()

            override fun onLost(network: Network) = settle()

            override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) = settle()
        }

    fun start() {
        if (registered) return
        lastKey = currentKey()
        connectivity.registerDefaultNetworkCallback(callback, handler)
        registered = true
    }

    fun stop() {
        if (!registered) return
        connectivity.unregisterNetworkCallback(callback)
        handler.removeCallbacks(notify)
        registered = false
    }

    /** The network requests go through now, if any. */
    fun activeNetwork(): Network? = connectivity.activeNetwork

    fun isConnected(): Boolean = capabilities() != null

    /**
     * Whether the Gladys at home may answer on this network: Wi-Fi, Ethernet, or a VPN
     * (to the home network). Never asked on mobile data alone, which saves the request.
     */
    fun mayReachHome(): Boolean {
        val capabilities = capabilities() ?: return false
        return HOME_TRANSPORTS.any { capabilities.hasTransport(it) }
    }

    private fun capabilities(): NetworkCapabilities? = connectivity.activeNetwork?.let { connectivity.getNetworkCapabilities(it) }

    private fun currentKey(): String {
        val network = connectivity.activeNetwork ?: return "none"
        val capabilities = connectivity.getNetworkCapabilities(network) ?: return "none"
        val transports = ALL_TRANSPORTS.filter { capabilities.hasTransport(it) }
        return "$network:$transports"
    }

    private fun settle() {
        handler.removeCallbacks(notify)
        handler.postDelayed(notify, Timing.NETWORK_DEBOUNCE_MS)
    }

    private companion object {
        val HOME_TRANSPORTS =
            listOf(
                NetworkCapabilities.TRANSPORT_WIFI,
                NetworkCapabilities.TRANSPORT_ETHERNET,
                NetworkCapabilities.TRANSPORT_VPN,
            )
        val ALL_TRANSPORTS = HOME_TRANSPORTS + NetworkCapabilities.TRANSPORT_CELLULAR
    }
}
