package design.youcancallmeben.huewidget

import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.asFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.net.InetAddress

class FoundBridgeTest {
    private val v4 = InetAddress.getByAddress(byteArrayOf(192.toByte(), 168.toByte(), 1, 20))
    private val v6 = InetAddress.getByAddress(ByteArray(16).also { it[0] = 0xfe.toByte(); it[1] = 0x80.toByte() })
    private val txt = mapOf("bridgeid" to "001788fffe000000".toByteArray(), "modelid" to "BSB002".toByteArray())

    private val one = FoundBridge("192.168.1.20", "001788fffe000000")
    private val other = FoundBridge("192.168.1.30", "001788fffe111111")

    @Test fun readsTheIpv4AddressAndBridgeId() {
        assertEquals(one, foundBridge(listOf(v6, v4), txt))
    }

    @Test fun skipsAnAnswerWithoutABridgeId() {
        assertNull(foundBridge(listOf(v4), mapOf("modelid" to "BSB002".toByteArray())))
        assertNull(foundBridge(listOf(v4), mapOf("bridgeid" to null)))
        assertNull(foundBridge(listOf(v4), mapOf("bridgeid" to ByteArray(0))))
    }

    @Test fun skipsAnAnswerWithoutAnIpv4Address() {
        assertNull(foundBridge(listOf(v6), txt))
        assertNull(foundBridge(emptyList(), txt))
    }

    /** A discovery that reports [bridges] and then stays open until it is stopped. */
    private var stopped = false
    private fun discovery(vararg bridges: FoundBridge) = flow {
        try {
            bridges.forEach { emit(it) }
            awaitCancellation()
        } finally {
            stopped = true
        }
    }

    @Test fun picksTheBridgeWithTheSavedIdWhateverItsCaseAndStopsLooking() = runBlocking {
        assertEquals(one.host, discovery(other, one).hostOf("001788FFFE000000", "192.168.1.99", 5_000))
        assertEquals(true, stopped)
    }

    @Test fun givesUpAfterTheTimeoutAndStopsLooking() = runBlocking {
        assertNull(discovery(other).hostOf(one.bridgeId, "192.168.1.99", 50))
        assertEquals(true, stopped)
    }

    @Test fun keepsWaitingPastTheAddressThatJustFailed() = runBlocking {
        val moved = one.copy(host = "192.168.1.21")

        assertEquals(moved.host, discovery(one, moved).hostOf(one.bridgeId, one.host, 5_000))
        assertEquals(moved.host, discovery(one, moved).hostOf(one.bridgeId, "${one.host}:443", 5_000))
        assertNull(discovery(one).hostOf(one.bridgeId, one.host, 50))
    }

    @Test fun waitsForAnUpdateThatHasAnIpv4Address() = runBlocking {
        val updates = listOf(emptyList(), listOf(v6), listOf(v6, v4))

        assertEquals(listOf(v6, v4), updates.asFlow().firstWithIpv4 { it })
        assertNull(listOf(listOf(v6)).asFlow().firstWithIpv4 { it })
    }

    @Test fun listsEachBridgeOnceAtItsLatestAddress() = runBlocking {
        val moved = one.copy(host = "192.168.1.21")

        assertEquals(listOf(moved, other), discovery(one, other, moved).allWithin(50))
        assertEquals(true, stopped)
    }
}
