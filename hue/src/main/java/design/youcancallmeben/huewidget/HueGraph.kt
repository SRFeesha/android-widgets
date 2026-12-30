package design.youcancallmeben.huewidget

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import design.youcancallmeben.huewidget.core.BridgeSetup
import design.youcancallmeben.huewidget.core.HueGateway
import design.youcancallmeben.huewidget.core.Light
import design.youcancallmeben.huewidget.core.Reason
import design.youcancallmeben.huewidget.core.Reply
import kotlinx.coroutines.CancellationException

/** What the jobs work with. A flavor and the widget put their own parts in when the app starts. */
object HueGraph {
    @Volatile var gateway: HueGateway = NotConnected

    /** Redraws the widget. */
    @Volatile var repaint: suspend () -> Unit = {}

    /** Finding and pairing a Bridge. */
    @Volatile var connector: Connector = NoConnector

    /**
     * Asks the launcher to add the widget; false if it can't, and the screen then says where to find
     * it. Filled in by the widget; while null, the screen has no "Add widget".
     */
    @Volatile var addWidget: ((Context) -> Boolean)? = null

    @Volatile var timerSeconds: Int = 300

    @Volatile internal var now: () -> Long = System::currentTimeMillis

    /** Time since boot, which setting the clock does not move. */
    @Volatile internal var elapsed: () -> Long = SystemClock::elapsedRealtime

    /** Which boot this is, or -1 where the system doesn't say. */
    @Volatile internal var boot: (Context) -> Int = {
        Settings.Global.getInt(it.contentResolver, Settings.Global.BOOT_COUNT, -1)
    }

    @Volatile internal var testStore: HueStore? = null

    fun store(context: Context): HueStore = testStore ?: HueStore(context)
}

private object NotConnected : HueGateway {
    private val refused = Reply.Refused(Reason.PAIR_AGAIN)
    override suspend fun setup(): Reply<BridgeSetup> = refused
    override suspend fun isOn(groupedLightId: String): Reply<Boolean> = refused
    override suspend fun setOn(groupedLightId: String, on: Boolean): Reply<Unit> = refused
    override suspend fun recall(sceneId: String): Reply<Unit> = refused
    override suspend fun startOffTimer(seconds: Int): Reply<Unit> = refused
    override suspend fun cancelOffTimer(): Reply<Unit> = refused
    override suspend fun lights(roomId: String): Reply<List<Light>> = refused
    override suspend fun setBrightness(lightId: String, percent: Double): Reply<Unit> = refused
}

/** Drawing the widget and arranging later reads must never decide whether a tap is sent. */
internal suspend fun bestEffort(action: suspend () -> Unit) {
    try {
        action()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
    }
}
