package design.youcancallmeben.huewidget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.glance.GlanceId
import androidx.glance.LocalContext
import androidx.glance.LocalSize
import androidx.glance.action.Action
import androidx.glance.action.ActionParameters
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionSendBroadcast
import androidx.glance.appwidget.provideContent
import design.youcancallmeben.widgetkit.CardSpec
import design.youcancallmeben.widgetkit.KeyCard
import design.youcancallmeben.widgetkit.keyClick
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

class HueWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = HueWidget()

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != TAP_ACTION) {
            super.onReceive(context, intent)
            return
        }
        // For every press, also one too old to send anything: it was still a press.
        val segments = intent.data?.pathSegments?.takeIf { it.size == 3 }
        val revision = segments?.get(2)?.toLongOrNull()
        if (segments == null || revision == null) return keyClick(context)
        val (key, target) = segments
        val pending = goAsync()
        CoroutineScope(Dispatchers.Default).launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                bestEffort { tapHue(context.applicationContext, key, target, revision) { keyClick(context) } }
            } finally {
                pending.finish()
            }
        }
    }
}

class HueWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val store = HueGraph.store(context)
        val sessions = SessionStore(context)
        val initial = store.state.first()
        val initialConnection = sessions.tapConnection()
        provideContent {
            val state by store.state.collectAsState(initial)
            val revision by SessionStore.changes.collectAsState()
            val connection by produceState(initialConnection, state.bridgeId, revision) {
                value = sessions.tapConnection()
            }
            HueKeys(state, connection, revision)
        }
    }
}

@Composable
private fun HueKeys(state: HueState, connection: TapConnection?, revision: Long) {
    val context = LocalContext.current
    val now = HueGraph.now()
    val size = LocalSize.current
    KeyCard(widgetCard(state, connection, revision, now, size.width.value, size.height.value)) { key ->
        val target = connection?.takeIf { it.revision == revision }?.let { state.tapTarget(key.id, now, it) }
        keyTap(state, key.id).action(context, key.id, target, revision)
    }
}

internal fun widgetCard(
    state: HueState, connection: TapConnection?, revision: Long, now: Long, width: Float, height: Float,
): CardSpec {
    val ready = connection?.let { it.revision == revision && it.matches(state) } == true
    return hueCard(if (ready) state else state.copy(setup = null), connection != null, now, width, height)
}

internal sealed interface KeyTap {
    data object Send : KeyTap

    /** [place] is the scene key whose editor to open, if any. */
    data class OpenApp(val place: String?) : KeyTap
}

/** A scene key with nothing to recall sends nothing: it opens the app to choose a scene. */
internal fun keyTap(state: HueState, keyId: String): KeyTap = when {
    keyId == CONNECT_KEY -> KeyTap.OpenApp(null)
    keyId.startsWith("scene:") && state.sceneKeyAt(keyId)?.scene?.missing != false ->
        KeyTap.OpenApp(state.sceneKeyAt(keyId)?.id)
    else -> KeyTap.Send
}

private const val TAP_ACTION = "design.youcancallmeben.huewidget.TAP"

// PendingIntent identity includes data, but ignores extras. Give each rendered binding its
// own URI so a repaint cannot replace the meaning of an older RemoteViews click.
internal fun hueTapIntent(context: Context, keyId: String, target: String?, revision: Long): Intent =
    Intent(context, HueWidgetReceiver::class.java).setAction(TAP_ACTION)
        .setData(target?.let {
            Uri.Builder().scheme("hue-widget").authority(context.packageName)
                .appendPath(tapKeyFingerprint(keyId)).appendPath(it).appendPath(revision.toString()).build()
        })

private fun KeyTap.action(context: Context, keyId: String, target: TapTarget?, revision: Long): Action = when (this) {
    KeyTap.Send -> actionSendBroadcast(hueTapIntent(context, keyId, target?.fingerprint, revision))
    is KeyTap.OpenApp ->
        if (place == null) actionStartActivity<HueActivity>()
        else actionStartActivity<HueActivity>(actionParametersOf(ActionParameters.Key<String>(EXTRA_PLACE) to place))
}

/** False when the launcher can't be asked. */
internal fun pinWidget(context: Context): Boolean {
    val manager = context.getSystemService(AppWidgetManager::class.java)
    return manager.isRequestPinAppWidgetSupported &&
        manager.requestPinAppWidget(ComponentName(context, HueWidgetReceiver::class.java), null, null)
}
