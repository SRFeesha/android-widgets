package design.youcancallmeben.huewidget

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import javax.net.SocketFactory
import kotlin.coroutines.resume

private const val WIFI_MILLIS = 1_000L

/**
 * Sockets bound to Wi-Fi, also while mobile data is the default network, for instance on a Wi-Fi
 * without internet. Null without Wi-Fi.
 */
suspend fun wifiSockets(context: Context): SocketFactory? {
    val connectivity = context.getSystemService(ConnectivityManager::class.java)
    var callback: ConnectivityManager.NetworkCallback? = null
    return try {
        withTimeoutOrNull(WIFI_MILLIS) {
            suspendCancellableCoroutine { continuation ->
                callback = object : ConnectivityManager.NetworkCallback() {
                    private var done = false

                    override fun onAvailable(network: Network) {
                        if (done) return
                        done = true
                        continuation.resume(network.socketFactory)
                    }
                }.also {
                    val wifi = NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI).build()
                    connectivity.registerNetworkCallback(wifi, it)
                }
            }
        }
    } finally {
        callback?.let(connectivity::unregisterNetworkCallback)
    }
}
