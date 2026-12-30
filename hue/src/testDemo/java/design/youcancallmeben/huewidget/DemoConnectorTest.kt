package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.PairReply
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DemoConnectorTest {
    @Test fun thePretendButtonIsPressedAfterAWhile() = runBlocking {
        val demo = DemoConnector()
        val host = demo.search().first().host
        val replies = List(4) { demo.pair(host) }
        assertEquals(List(3) { PairReply.PressButton }, replies.take(3))
        assertTrue(replies.last() is PairReply.Paired)
        // And again, after disconnecting.
        assertEquals(PairReply.PressButton, demo.pair(host))
    }
}
