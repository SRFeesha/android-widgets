package design.youcancallmeben.huewidget

import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.work.Configuration
import androidx.work.CoroutineWorker
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.WorkManager
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import design.youcancallmeben.huewidget.core.BridgeSetup
import design.youcancallmeben.huewidget.core.HueGateway
import design.youcancallmeben.huewidget.core.Light
import design.youcancallmeben.huewidget.core.Reply
import org.robolectric.RuntimeEnvironment
import java.io.File
import java.util.Collections

/** Records every call that changes something. Answers come from the `var`s. */
class FakeGateway : HueGateway {
    val changes: MutableList<String> = Collections.synchronizedList(mutableListOf())
    val reads: MutableList<String> = Collections.synchronizedList(mutableListOf())
    var read: suspend (String) -> Reply<Boolean> = { Reply.Ok(false) }
    var answer: suspend (String) -> Reply<Unit> = { Reply.Ok(Unit) }
    var bridge: suspend () -> Reply<BridgeSetup> = { error("not used by taps") }
    var lamps: List<Light> = emptyList()

    private suspend fun change(what: String): Reply<Unit> {
        changes += what
        return answer(what)
    }

    override suspend fun setup(): Reply<BridgeSetup> = bridge()
    override suspend fun isOn(groupedLightId: String): Reply<Boolean> {
        reads += groupedLightId
        return read(groupedLightId)
    }
    override suspend fun setOn(groupedLightId: String, on: Boolean) = change("set $groupedLightId $on")
    override suspend fun recall(sceneId: String) = change("recall $sceneId")
    override suspend fun startOffTimer(seconds: Int) = change("start $seconds")
    override suspend fun cancelOffTimer() = change("cancel")
    override suspend fun lights(roomId: String): Reply<List<Light>> {
        reads += roomId
        return Reply.Ok(lamps)
    }
    override suspend fun setBrightness(lightId: String, percent: Double) = change("dim $lightId $percent")
}

val testSetup = Setup(
    first = 
        SavedRoom("bed", "Bedroom", "🛏️", "g-bed", keys = listOf(SceneKey("low", "Low", "🌙", scene = BoundScene("s-low", "Low")))),
    second = SavedRoom(
        "top", "Upstairs", "⬆️", "g-top",
        keys = listOf(
            SceneKey("chill", "Chill", "🛋️", scene = BoundScene("s-old", "Old", missing = true)),
            SceneKey("gaming", "Gaming", "🎮"),
            SceneKey("film", "Film", "🎬", scene = BoundScene("s-film", "Film")),
        ),
    ),
    allLightsId = "g-all",
)

private class Idle(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork() = Result.success()
}

/** A clean [HueGraph] with a real DataStore, a fake Bridge, a hand-set clock and test WorkManager. */
class HueFixture {
    val context: Context = RuntimeEnvironment.getApplication()
    val gateway = FakeGateway()
    @Volatile var now = System.currentTimeMillis()
    @Volatile var elapsed = 1_000_000L
    @Volatile var boot = 3
    var repaints = 0
    @Volatile var runReads = false
    val store: HueStore

    init {
        val file = File(context.cacheDir, "${java.util.UUID.randomUUID()}.preferences_pb")
        store = HueStore(PreferenceDataStoreFactory.create { file })
        HueGraph.gateway = gateway
        HueGraph.repaint = { repaints++ }
        HueGraph.now = { now }
        HueGraph.elapsed = { elapsed }
        HueGraph.boot = { boot }
        HueGraph.timerSeconds = 300
        HueGraph.testStore = store
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).setWorkerFactory(object : WorkerFactory() {
                // Unless a test asks, the reads that follow a tap don't run and rewrite what it checks.
                override fun createWorker(appContext: Context, name: String, params: WorkerParameters): ListenableWorker? =
                    if (name == RoomReadJob::class.java.name && !runReads) Idle(appContext, params) else null
            }).build(),
        )
    }

    val manager: WorkManager get() = WorkManager.getInstance(context)

    fun passTime(millis: Long) {
        now += millis
        elapsed += millis
    }

    suspend fun setUp(change: (HueState) -> HueState = { it }) = store.update { change(it.copy(setup = testSetup)) }
}
