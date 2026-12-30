package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.BridgeSession
import design.youcancallmeben.huewidget.core.PairReply
import design.youcancallmeben.huewidget.core.Reason
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ConnectTest {
    private val paired = PairReply.Paired(BridgeSession("ABC", "10.0.0.2", "key", "pin"))
    private var tries = 0

    @Test fun itKeepsAskingUntilTheButtonIsPressed() = runTest {
        val reply = pairUntilPressed({ currentTime }) { if (++tries < 3) PairReply.PressButton else paired }
        assertEquals(paired, reply)
        assertEquals(3, tries)
    }

    @Test fun itGivesUpAfterThirtySeconds() = runTest {
        val reply = pairUntilPressed({ currentTime }) { tries++; PairReply.PressButton }
        assertEquals(PairReply.PressButton, reply)
        assertEquals(30_000L, currentTime)
        assertEquals(16, tries)
    }

    @Test fun aFailureIsNotAskedAgain() = runTest {
        val failed = PairReply.Failed(Reason.NO_BRIDGE)
        assertEquals(failed, pairUntilPressed({ currentTime }) { tries++; failed })
        assertEquals(1, tries)
    }

    @Test fun cancellingStopsTheAsking() = runTest {
        val job = async { pairUntilPressed({ currentTime }) { tries++; PairReply.PressButton } }
        advanceTimeBy(5_000)
        job.cancel()
        advanceUntilIdle()
        assertEquals(3, tries)
    }

    @Test fun aTypedAddressIsTrimmedToTheHost() {
        assertEquals("192.168.1.5", cleanAddress("  https://192.168.1.5/  "))
        assertEquals("192.168.1.5", cleanAddress("HTTP://192.168.1.5/debug"))
        assertEquals("", cleanAddress("   "))
    }

    @Test fun anEmojiFieldKeepsTheLastCharacterTyped() {
        assertEquals("🍿", lastGrapheme("🎬🍿"))
        assertEquals("👩‍🍳", lastGrapheme("🎬👩‍🍳"))
        assertEquals(true, isSingleEmoji("🛏️"))
        assertEquals(false, isSingleEmoji("a"))
        assertEquals(false, isSingleEmoji(""))
    }
}
