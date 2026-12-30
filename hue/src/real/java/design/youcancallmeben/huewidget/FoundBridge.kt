package design.youcancallmeben.huewidget

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.withTimeoutOrNull
import java.net.Inet4Address
import java.net.InetAddress

/** Null when the announcement lacks what we need. Bridges have an IPv4 address; that's the one used. */
internal fun foundBridge(addresses: List<InetAddress>, txt: Map<String, ByteArray?>): FoundBridge? {
    val host = addresses.firstNotNullOfOrNull { (it as? Inet4Address)?.hostAddress } ?: return null
    val bridgeId = txt["bridgeid"]?.decodeToString().takeUnless { it.isNullOrBlank() } ?: return null
    return FoundBridge(host, bridgeId)
}

/**
 * The address of the Bridge with this ID other than [failedHost], or null. An old announcement can
 * still name the address that just failed, so it waits for another. The Bridge's own API writes the
 * ID in capitals, mDNS doesn't.
 */
internal suspend fun Flow<FoundBridge>.hostOf(bridgeId: String, failedHost: String, timeoutMillis: Long): String? =
    withTimeoutOrNull(timeoutMillis) {
        firstOrNull {
            // A typed address may carry a port.
            it.bridgeId.equals(bridgeId, ignoreCase = true) && it.host != failedHost.substringBefore(':')
        }?.host
    }

/** The first answer with an IPv4 address among the updates on one service. */
internal suspend fun <T> Flow<T>.firstWithIpv4(addresses: (T) -> List<InetAddress>): T? =
    firstOrNull { update -> addresses(update).any { it is Inet4Address } }

/** Every Bridge heard from in [timeoutMillis]. */
internal suspend fun Flow<FoundBridge>.allWithin(timeoutMillis: Long): List<FoundBridge> {
    val bridges = linkedMapOf<String, FoundBridge>()
    withTimeoutOrNull(timeoutMillis) { collect { bridges[it.bridgeId.lowercase()] = it } }
    return bridges.values.toList()
}
