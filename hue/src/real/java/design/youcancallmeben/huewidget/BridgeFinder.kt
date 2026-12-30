package design.youcancallmeben.huewidget

import android.content.Context
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import androidx.annotation.RequiresApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume

private const val SERVICE_TYPE = "_hue._tcp"
private const val SEARCH_MILLIS = 4_000L
private const val RESOLVE_MILLIS = 2_000L

/** Finds Bridges on the local network with mDNS. Discovery stops as soon as nobody is waiting. */
class BridgeFinder(context: Context) {
    private val nsd = context.getSystemService(NsdManager::class.java)

    suspend fun findAll(): List<FoundBridge> = discover().allWithin(SEARCH_MILLIS)

    suspend fun find(bridgeId: String, failedHost: String): String? =
        discover().hostOf(bridgeId, failedHost, SEARCH_MILLIS)

    private fun discover(): Flow<FoundBridge> = channelFlow {
        val services = Channel<NsdServiceInfo>(Channel.UNLIMITED)
        val listener = object : NsdManager.DiscoveryListener {
            override fun onServiceFound(info: NsdServiceInfo) {
                services.trySend(info)
            }

            override fun onStartDiscoveryFailed(serviceType: String, errorCode: Int) {
                services.close()
            }

            override fun onDiscoveryStarted(serviceType: String) = Unit
            override fun onDiscoveryStopped(serviceType: String) = Unit
            override fun onServiceLost(info: NsdServiceInfo) = Unit
            override fun onStopDiscoveryFailed(serviceType: String, errorCode: Int) = Unit
        }
        nsd.discoverServices(SERVICE_TYPE, NsdManager.PROTOCOL_DNS_SD, listener)
        // One at a time: before Android 14, NsdManager resolves only one service at once.
        launch {
            for (service in services) {
                val resolved = withTimeoutOrNull(RESOLVE_MILLIS) { resolve(service) } ?: continue
                val addresses = if (Build.VERSION.SDK_INT >= 34) {
                    resolved.hostAddresses
                } else {
                    @Suppress("DEPRECATION")
                    listOfNotNull(resolved.host)
                }
                foundBridge(addresses, resolved.attributes)?.let { send(it) }
            }
            close()
        }
        awaitClose {
            // Throws if discovery never started; there is nothing to stop then.
            runCatching { nsd.stopServiceDiscovery(listener) }
        }
    }

    private suspend fun resolve(service: NsdServiceInfo): NsdServiceInfo? =
        if (Build.VERSION.SDK_INT >= 34) resolveWithCallback(service) else resolveOnce(service)

    @RequiresApi(34)
    private suspend fun resolveWithCallback(service: NsdServiceInfo): NsdServiceInfo? = callbackFlow {
        val callback = object : NsdManager.ServiceInfoCallback {
            // The first updates can come before the IPv4 address does.
            override fun onServiceUpdated(info: NsdServiceInfo) {
                trySend(info)
            }

            override fun onServiceInfoCallbackRegistrationFailed(errorCode: Int) {
                close()
            }

            override fun onServiceLost() = Unit
            override fun onServiceInfoCallbackUnregistered() = Unit
        }
        nsd.registerServiceInfoCallback(service, Runnable::run, callback)
        awaitClose {
            // Throws if the registration failed; there is nothing to unregister then.
            runCatching { nsd.unregisterServiceInfoCallback(callback) }
        }
    }.firstWithIpv4 { it.hostAddresses }

    /** Android 12 and 13. A resolve there can't be cancelled, but its listener is used only once. */
    // Limit: one that outlives its timeout makes the next resolve there fail with "already active".
    @Suppress("DEPRECATION")
    private suspend fun resolveOnce(service: NsdServiceInfo): NsdServiceInfo? =
        suspendCancellableCoroutine { continuation ->
            nsd.resolveService(
                service,
                object : NsdManager.ResolveListener {
                    override fun onServiceResolved(info: NsdServiceInfo) = continuation.resume(info)
                    override fun onResolveFailed(info: NsdServiceInfo, errorCode: Int) = continuation.resume(null)
                },
            )
        }
}
