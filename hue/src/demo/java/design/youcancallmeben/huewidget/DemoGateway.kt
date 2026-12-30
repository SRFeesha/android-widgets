package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.BridgeSetup
import design.youcancallmeben.huewidget.core.HueGateway
import design.youcancallmeben.huewidget.core.Light
import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.Reply
import design.youcancallmeben.huewidget.core.Room
import design.youcancallmeben.huewidget.core.Scene
import kotlinx.coroutines.delay

private const val BEDROOM = "demo-bedroom-lights"
private const val UPSTAIRS = "demo-upstairs-lights"
private const val ALL = "demo-all-lights"

/**
 * A pretend Bridge, forgotten with the process. Some scenes misbehave on purpose, so every key state
 * can be seen: Gaming fails, Film gets no clear answer and Productivity is slow.
 */
class DemoGateway(private val now: () -> Long = System::currentTimeMillis) : HueGateway {
    private val on = mutableMapOf(BEDROOM to false, UPSTAIRS to true)
    private var offAt: Long? = null
    private val levels = mutableMapOf("demo-ceiling" to 100.0, "demo-lamp" to 60.0, "demo-strip" to 30.0)

    private val scenes = listOf(
        Scene("demo-low", "Low", "demo-bedroom"),
        Scene("demo-chill", "Chill", "demo-upstairs"),
        Scene("demo-gaming", "Gaming", "demo-upstairs"),
        Scene("demo-film", "Film", "demo-upstairs"),
        Scene("demo-productivity", "Productivity", "demo-upstairs"),
    )

    override suspend fun setup(): Reply<BridgeSetup> = Reply.Ok(
        BridgeSetup(
            listOf(
                Room("demo-bedroom", "Bedroom", BEDROOM),
                Room("demo-upstairs", "Upstairs", UPSTAIRS),
            ),
            scenes,
            ALL,
        ),
    )

    @Synchronized private fun runTimer() {
        if (offAt?.let { now() >= it } == true) {
            offAt = null
            on.keys.forEach { on[it] = false }
        }
    }

    @Synchronized private fun switch(groupedLightId: String, to: Boolean) {
        runTimer()
        if (groupedLightId == ALL) on.keys.forEach { on[it] = to } else on[groupedLightId] = to
    }

    override suspend fun isOn(groupedLightId: String): Reply<Boolean> = synchronized(this) {
        runTimer()
        Reply.Ok(if (groupedLightId == ALL) on.values.any { it } else on[groupedLightId] == true)
    }

    override suspend fun setOn(groupedLightId: String, on: Boolean): Reply<Unit> {
        switch(groupedLightId, on)
        return Reply.Ok(Unit)
    }

    override suspend fun recall(sceneId: String): Reply<Unit> {
        val scene = scenes.firstOrNull { it.id == sceneId } ?: return Reply.Refused(Reason.FAILED)
        when (scene.name) {
            "Gaming" -> return Reply.Refused(Reason.FAILED)
            "Film" -> return Reply.Unclear
            "Productivity" -> delay(6_000)
        }
        switch(if (scene.roomId == "demo-bedroom") BEDROOM else UPSTAIRS, true)
        return Reply.Ok(Unit)
    }

    override suspend fun lights(roomId: String): Reply<List<Light>> = synchronized(this) {
        runTimer()
        val lit = on[if (roomId == "demo-bedroom") BEDROOM else UPSTAIRS] == true
        Reply.Ok(if (roomId == "demo-bedroom") emptyList() else levels.map { Light(it.key, lit, it.value, 2.0) })
    }

    override suspend fun setBrightness(lightId: String, percent: Double): Reply<Unit> = synchronized(this) {
        levels[lightId] = percent
        Reply.Ok(Unit)
    }

    @Synchronized private fun timer(at: Long?) {
        runTimer()
        offAt = at
    }

    override suspend fun startOffTimer(seconds: Int): Reply<Unit> {
        timer(now() + seconds * 1_000L)
        return Reply.Ok(Unit)
    }

    override suspend fun cancelOffTimer(): Reply<Unit> {
        timer(null)
        return Reply.Ok(Unit)
    }
}
