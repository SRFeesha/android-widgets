package design.youcancallmeben.huewidget.core

import kotlinx.coroutines.withContext
import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.math.abs
import kotlin.math.roundToInt

sealed interface HueTap {
    data class Room(val groupedLightId: String) : HueTap
    data class Scene(val sceneId: String) : HueTap
    data class AllOff(val allLightsId: String) : HueTap
    data class Timer(val running: Boolean) : HueTap
    data class Dim(val roomId: String) : HueTap
}

sealed interface TapResult {
    data class RoomNow(val on: Boolean) : TapResult
    data object SceneSet : TapResult
    /** [timerGone] is false when a countdown of ours may still be running on the Bridge. */
    data class AllOff(val timerGone: Boolean) : TapResult
    data class TimerSet(val offAtMillis: Long) : TapResult
    data object TimerCancelled : TapResult
    /** [percent] is where the brightest light ended up. */
    data class Dimmed(val percent: Int) : TapResult
    data object NothingToDim : TapResult
    data class Refused(val reason: Reason) : TapResult
    data object Unclear : TapResult
}

/**
 * Carries the tap's `mayStillSend` to the gateway, which may have to read again between being
 * called and sending.
 */
internal class SendCheck(val mayStillSend: () -> Boolean) : AbstractCoroutineContextElement(SendCheck) {
    companion object Key : CoroutineContext.Key<SendCheck>
}

private val DIM_STEPS = listOf(25, 50, 75)
/** The Bridge rounds what it is told, so a light set to a step reads a little off it. */
private const val NEAR = 2.0

/** The step after the one [brightest] is at; from anywhere else, the lowest. */
private fun nextStep(brightest: Double): Int {
    val at = DIM_STEPS.indexOfFirst { abs(brightest - it) <= NEAR }
    return DIM_STEPS[if (at < 0) 0 else (at + 1) % DIM_STEPS.size]
}

/** Runs the tap and carries its deadline through any timer requests. */
class HueActions(
    private val gateway: HueGateway,
    private val now: () -> Long,
    private val timerSeconds: Int = 300,
) {
    suspend fun perform(tap: HueTap, mayStillSend: () -> Boolean): TapResult = when (tap) {
        is HueTap.Room -> when (val read = gateway.isOn(tap.groupedLightId)) {
            // Partly on reads as on, so it all goes off.
            is Reply.Ok -> send(mayStillSend, { TapResult.RoomNow(!read.value) }) {
                gateway.setOn(tap.groupedLightId, !read.value)
            }
            is Reply.Refused -> TapResult.Refused(read.reason)
            // Nothing was changed by a read.
            Reply.Unclear -> TapResult.Refused(Reason.FAILED)
        }

        is HueTap.Scene -> send(mayStillSend, { TapResult.SceneSet }) { gateway.recall(tap.sceneId) }

        is HueTap.AllOff -> {
            val off = send(mayStillSend, { TapResult.AllOff(timerGone = false) }) {
                gateway.setOn(tap.allLightsId, false)
            }
            // Confirmed lights-off still counts if the deadline prevents deleting the timer.
            if (off is TapResult.AllOff) {
                val timer = withContext(SendCheck(mayStillSend)) { gateway.cancelOffTimer() }
                TapResult.AllOff(timerGone = timer is Reply.Ok)
            } else off
        }

        is HueTap.Dim -> when (val read = gateway.lights(tap.roomId)) {
            is Reply.Ok -> dim(read.value, mayStillSend)
            is Reply.Refused -> TapResult.Refused(read.reason)
            Reply.Unclear -> TapResult.Refused(Reason.FAILED)
        }

        is HueTap.Timer -> if (tap.running) {
            send(mayStillSend, { TapResult.TimerCancelled }) { gateway.cancelOffTimer() }
        } else {
            send(mayStillSend, { TapResult.TimerSet(now() + timerSeconds * 1_000L) }) {
                gateway.startOffTimer(timerSeconds)
            }
        }
    }

    /**
     * Scales every lit light by one factor, so they keep their ratio. Each is its own send; the first
     * that fails stops the rest, and once any has changed a failure means the room is half done.
     */
    private suspend fun dim(lights: List<Light>, mayStillSend: () -> Boolean): TapResult {
        // One write for each light, also if the Bridge lists it twice.
        val lit = lights.filter { it.on && it.brightness != null }.distinctBy { it.id }
        val brightest = lit.maxOfOrNull { it.brightness!! } ?: return TapResult.NothingToDim
        val step = nextStep(brightest)
        var changed = false
        for (light in lit) {
            val scaled = light.brightness!! * step / brightest
            val percent = (scaled.coerceIn(maxOf(light.minBrightness ?: 1.0, 1.0), 100.0) * 100).roundToInt() / 100.0
            val result = send(mayStillSend, { TapResult.Dimmed(step) }) { gateway.setBrightness(light.id, percent) }
            if (result !is TapResult.Dimmed) return if (changed) TapResult.Unclear else result
            changed = true
        }
        return TapResult.Dimmed(step)
    }

    private suspend fun send(
        mayStillSend: () -> Boolean,
        done: () -> TapResult,
        change: suspend () -> Reply<Unit>,
    ): TapResult {
        if (!mayStillSend()) return TapResult.Refused(Reason.FAILED)
        return when (val reply = withContext(SendCheck(mayStillSend)) { change() }) {
            is Reply.Ok -> done()
            is Reply.Refused -> TapResult.Refused(reply.reason)
            Reply.Unclear -> TapResult.Unclear
        }
    }
}
