package design.youcancallmeben.huewidget.core

import kotlinx.serialization.Serializable

@Serializable
data class BridgeSession(val bridgeId: String, val host: String, val appKey: String, val certSha256: String)

data class Room(val id: String, val name: String, val groupedLightId: String)

data class Scene(val id: String, val name: String, val roomId: String)

/** A single light. [brightness] is null for one that can't dim. */
data class Light(val id: String, val on: Boolean, val brightness: Double?, val minBrightness: Double?)

data class BridgeSetup(val rooms: List<Room>, val scenes: List<Scene>, val allLightsId: String)

sealed interface Reply<out T> {
    data class Ok<T>(val value: T) : Reply<T>

    /** Certainly not applied. */
    data class Refused(val reason: Reason) : Reply<Nothing>

    /** Sending began and no clear answer came back. */
    data object Unclear : Reply<Nothing>
}

enum class Reason {
    NO_BRIDGE,
    PAIR_AGAIN,

    /** Something else answered at the saved address. Nothing was sent to it. */
    WRONG_CERTIFICATE,
    FAILED,
}

interface HueGateway {
    suspend fun setup(): Reply<BridgeSetup>
    suspend fun isOn(groupedLightId: String): Reply<Boolean>
    suspend fun setOn(groupedLightId: String, on: Boolean): Reply<Unit>
    suspend fun recall(sceneId: String): Reply<Unit>
    suspend fun startOffTimer(seconds: Int): Reply<Unit>
    suspend fun cancelOffTimer(): Reply<Unit>
    suspend fun lights(roomId: String): Reply<List<Light>>
    suspend fun setBrightness(lightId: String, percent: Double): Reply<Unit>
}
