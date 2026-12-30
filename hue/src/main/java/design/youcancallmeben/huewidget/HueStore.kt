package design.youcancallmeben.huewidget

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** The scene a key recalls. [name] is the Bridge's. */
@Serializable
data class BoundScene(
    val id: String,
    val name: String,
    /** No longer on the Bridge. */
    val missing: Boolean = false,
)

/**
 * A fixed place for a scene on the card. Its [id], name and emoji are the key's own: binding another
 * scene, or losing one, never changes them.
 */
@Serializable
data class SceneKey(
    val id: String,
    val name: String,
    val emoji: String,
    val hidden: Boolean = false,
    val scene: BoundScene? = null,
)

@Serializable
data class SavedRoom(
    val id: String,
    val name: String,
    val emoji: String,
    val groupedLightId: String,
    val nameEdited: Boolean = false,
    val emojiEdited: Boolean = false,
    val keys: List<SceneKey> = emptyList(),
)

/** What the widget shows: a room with one scene key, and a room with four. */
@Serializable
data class Setup(val first: SavedRoom?, val second: SavedRoom?, val allLightsId: String) {
    val rooms: List<SavedRoom> get() = listOfNotNull(first, second)
}

enum class KeyKind { SENDING, DONE, FAILED }

@Serializable
data class KeyEvent(val kind: KeyKind, val text: String, val atMillis: Long)

@Serializable
data class HueState(
    val setup: Setup? = null,
    /** Which Bridge [setup] belongs to. Never shown. */
    val bridgeId: String? = null,
    /** Last known, by room id. */
    val roomsOn: Map<String, Boolean> = emptyMap(),
    val offAtMillis: Long? = null,
    /**
     * A timer start that got no clear answer, or none yet, may be running until then. Never shown:
     * only Disconnect asks, so that it cancels or warns.
     */
    val offMaybeUntilMillis: Long? = null,
    /** By room id: how many taps may have changed it, so that an older read doesn't undo one. */
    val roomTaps: Map<String, Int> = emptyMap(),
    /** By key id: see [roomKey], [sceneKey], [ALL_OFF_KEY] and [TIMER_KEY]. */
    val keys: Map<String, KeyEvent> = emptyMap(),
) {
    /** The key's event as it reads at [now]: a send nobody finished is one we know nothing about. */
    fun keyEvent(keyId: String, now: Long): KeyEvent? {
        val event = keys[keyId] ?: return null
        if (event.kind != KeyKind.SENDING || now - event.atMillis in 0..STUCK_AFTER_MILLIS) return event
        return KeyEvent(KeyKind.FAILED, CHECK_LIGHTS, event.atMillis + STUCK_AFTER_MILLIS)
    }

    fun timerRunning(now: Long): Boolean = offAtMillis != null && offAtMillis > now

    /** The countdown running at [now], by when it ends. */
    fun countdown(now: Long): Long? = offAtMillis?.takeIf { timerRunning(now) }

    /** A countdown of ours may be on the Bridge at [now], confirmed or not. */
    fun timerMayRun(now: Long): Boolean = timerRunning(now) || (offMaybeUntilMillis ?: 0) > now

    fun sceneKeyAt(keyId: String): SceneKey? =
        setup?.rooms?.flatMap { it.keys }?.firstOrNull { "scene:${it.id}" == keyId }
}

fun roomKey(roomId: String) = "room:$roomId"
fun sceneKey(placeId: String) = "scene:$placeId"
fun dimKey(roomId: String) = "dim:$roomId"
const val ALL_OFF_KEY = "alloff"
const val TIMER_KEY = "timer"

internal const val CHECK_LIGHTS = "Check lights"
private const val STUCK_AFTER_MILLIS = 30_000L

internal val emptyWhenDamaged = ReplaceFileCorruptionHandler { emptyPreferences() }
private val Context.hueDataStore by preferencesDataStore(name = "hue", corruptionHandler = emptyWhenDamaged)
private val STATE = stringPreferencesKey("state")
private val json = Json { ignoreUnknownKeys = true }

private fun Preferences.state(): HueState =
    this[STATE]?.let { runCatching { json.decodeFromString<HueState>(it) }.getOrNull() } ?: HueState()

class HueStore(private val data: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.hueDataStore)

    val state: Flow<HueState> = data.data.map { it.state() }

    suspend fun current(): HueState = state.first()

    /** [transform] sees the latest state, in one transaction. */
    suspend fun update(transform: (HueState) -> HueState) {
        data.edit { it[STATE] = json.encodeToString(transform(it.state())) }
    }
}
