package design.youcancallmeben.huewidget

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HueStoreTest {
    @get:Rule val folder = TemporaryFolder()

    private val saved = HueState(
        setup = Setup(
            first = SavedRoom(
                "r", "Bedroom", "🛏️", "g",
                keys = listOf(SceneKey("low", "Low", "🌙", hidden = true, scene = BoundScene("s", "Low", missing = true))),
            ),
            second = null,
            allLightsId = "all",
        ),
        roomsOn = mapOf("r" to true),
        roomTaps = mapOf("r" to 2),
        offAtMillis = 5,
        keys = mapOf("room:r" to KeyEvent(KeyKind.DONE, "On", 7)),
    )

    /** A store on [file], closed again before the next one opens the same file. */
    private fun <T> onFile(file: File, use: suspend (HueStore) -> T): T = runBlocking {
        val job = Job()
        val data = PreferenceDataStoreFactory.create(
            corruptionHandler = emptyWhenDamaged, scope = CoroutineScope(Dispatchers.IO + job),
        ) { file }
        try {
            use(HueStore(data))
        } finally {
            job.cancelAndJoin()
        }
    }

    private fun file() = File(folder.root, "hue.preferences_pb")

    @Test fun whatIsSavedComesBack() {
        val file = file()
        onFile(file) { it.update { saved } }
        assertEquals(saved, onFile(file) { it.current() })
    }

    @Test fun aDamagedFileIsReplacedWithAnEmptyOne() {
        val file = file()
        file.writeBytes(byteArrayOf(9, 9, 9, 9, 9))
        onFile(file) {
            assertEquals(HueState(), it.current())
            it.update { saved }
        }
        assertEquals(saved, onFile(file) { it.current() })
    }

    @Test fun unreadableJsonReadsAsEmpty() = runBlocking {
        val job = Job()
        val data = PreferenceDataStoreFactory.create(scope = CoroutineScope(Dispatchers.IO + job)) { file() }
        data.edit { it[stringPreferencesKey("state")] = "{not json" }
        assertEquals(HueState(), HueStore(data).current())
        job.cancelAndJoin()
    }

    @Test fun aSendingKeyOlderThanThirtySecondsReadsAsCheckLights() {
        val state = HueState(keys = mapOf("alloff" to KeyEvent(KeyKind.SENDING, "", 1_000)))
        assertEquals(KeyKind.SENDING, state.keyEvent("alloff", 31_000)?.kind)
        assertEquals(KeyEvent(KeyKind.FAILED, "Check lights", 31_000), state.keyEvent("alloff", 31_001))
        // A clock set back must not keep a key sending for hours.
        assertEquals(KeyKind.FAILED, state.keyEvent("alloff", 999)?.kind)
        assertNull(state.keyEvent("timer", 1_000))
    }
}
