package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.Reply
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DemoGatewayTest {
    private var now = 0L
    private val demo = DemoGateway { now }

    private suspend fun on(): List<Boolean> {
        val setup = (demo.setup() as Reply.Ok).value
        return setup.rooms.map { (demo.isOn(it.groupedLightId) as Reply.Ok).value }
    }

    private suspend fun scene(name: String) =
        (demo.setup() as Reply.Ok).value.scenes.single { it.name == name }.id

    @Test fun bedroomStartsOffAndUpstairsStartsOn() = runTest {
        val setup = defaultSetup((demo.setup() as Reply.Ok).value)
        assertEquals(listOf("Bedroom", "Upstairs"), setup.rooms.map { it.name })
        val keys = setup.rooms.flatMap { it.keys }
        assertEquals(listOf("low", "chill", "gaming", "film", "productivity"), keys.map { it.id })
        assertEquals(listOf("Low", "Chill", "Gaming", "Film", "Productivity"), keys.map { it.scene?.name })
        assertEquals(listOf(false, true), on())
    }

    @Test fun roomsSwitchAndAllLightsGoOff() = runTest {
        val setup = (demo.setup() as Reply.Ok).value
        demo.setOn(setup.rooms[0].groupedLightId, true)
        assertEquals(listOf(true, true), on())
        demo.setOn(setup.allLightsId, false)
        assertEquals(listOf(false, false), on())
    }

    @Test fun gamingFailsAndFilmGetsNoClearAnswer() = runTest {
        demo.setOn((demo.setup() as Reply.Ok).value.rooms[1].groupedLightId, false)
        assertEquals(Reply.Refused(Reason.FAILED), demo.recall(scene("Gaming")))
        assertEquals(Reply.Unclear, demo.recall(scene("Film")))
        assertEquals(listOf(false, false), on())
    }

    @Test fun productivityTakesSixSecondsAndTurnsItsRoomOn() = runTest {
        demo.setOn((demo.setup() as Reply.Ok).value.rooms[1].groupedLightId, false)
        val id = scene("Productivity")
        val started = currentTime
        assertEquals(Reply.Ok(Unit), demo.recall(id))
        assertEquals(6_000, currentTime - started)
        assertEquals(listOf(false, true), on())
    }

    @Test fun aSceneTurnsOnlyItsOwnRoomOn() = runTest {
        assertEquals(Reply.Ok(Unit), demo.recall(scene("Low")))
        assertEquals(listOf(true, true), on())
    }

    @Test fun theTimerTurnsEverythingOffWhenItEnds() = runTest {
        demo.startOffTimer(30)
        now = 29_999
        assertEquals(listOf(false, true), on())
        now = 30_000
        assertEquals(listOf(false, false), on())
    }

    @Test fun aCancelledTimerTurnsNothingOff() = runTest {
        demo.startOffTimer(30)
        demo.cancelOffTimer()
        now = 30_000
        assertEquals(listOf(false, true), on())
    }
}
