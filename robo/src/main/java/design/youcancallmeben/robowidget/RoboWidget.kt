package design.youcancallmeben.robowidget

import android.content.Context
import android.content.Intent
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.glance.GlanceId
import androidx.glance.LocalSize
import androidx.glance.action.actionParametersOf
import androidx.glance.action.actionStartActivity
import androidx.glance.appwidget.GlanceAppWidget
import androidx.glance.appwidget.GlanceAppWidgetReceiver
import androidx.glance.appwidget.SizeMode
import androidx.glance.appwidget.action.actionRunCallback
import androidx.glance.appwidget.action.actionStartActivity as actionStartAppIntent
import androidx.glance.appwidget.provideContent
import design.youcancallmeben.robowidget.core.Labels
import design.youcancallmeben.robowidget.core.RoutineEntry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import design.youcancallmeben.widgetkit.KeyCard

class RoboWidgetReceiver : GlanceAppWidgetReceiver() {
    override val glanceAppWidget = RoboWidget()
}

class RoboWidget : GlanceAppWidget() {
    override val sizeMode = SizeMode.Exact

    override suspend fun provideGlance(context: Context, id: GlanceId) {
        val initialRoutines = Graph.settings.routines.first()
        val initialStates = Graph.settings.tiles.first()
        val initiallyLoggedIn = withContext(Dispatchers.IO) { Graph.repo.session() != null }
        val appIntent = context.packageManager.getLaunchIntentForPackage("com.roborock.smart")
            ?: Intent(context, MainActivity::class.java)
        provideContent {
            val routines by Graph.settings.routines.collectAsState(initialRoutines)
            val states by Graph.settings.tiles.collectAsState(initialStates)
            val sessionPresent by Graph.secrets.sessionPresent.collectAsState()
            KeyWidget(routines, states, sessionPresent ?: initiallyLoggedIn, appIntent)
        }
    }
}

internal sealed interface KeyTap {
    data class Send(val target: String) : KeyTap
    data object Roborock : KeyTap
    data object OpenApp : KeyTap
}

/** One key: what is drawn on it, what a screen reader says, and what a tap does. */
internal class KeyZone(val face: KeyFace, val description: String, val tap: KeyTap)

internal class WidgetKeys(val grid: WidgetGrid, val zones: Map<KeyAction, KeyZone>)

internal fun widgetKeys(
    width: Float, height: Float, routines: List<RoutineEntry>, states: Map<String, WidgetState>, loggedIn: Boolean, now: Long,
): WidgetKeys {
    val shown = if (loggedIn) routines.filter { it.visible }.take(WidgetGrid.MAX_ROUTINES) else emptyList()
    val standIn = when {
        !loggedIn -> "Log in"
        shown.isEmpty() -> "Choose routines"
        else -> null
    }
    val grid = WidgetGrid(width, height, shown.size, standIn != null)
    fun zone(tap: KeyTap, face: KeyFace, name: String = face.name) =
        KeyZone(face, if (face.status.label.isEmpty()) name else "$name, ${face.status.label}", tap)
    fun send(target: String, name: String, spoken: String, emoji: String = "") = zone(
        KeyTap.Send(target),
        KeyFace(name, emoji, states[target].keyStatus(now)),
        spoken,
    )
    return WidgetKeys(grid, grid.keys.associate { key ->
        key.action to when (val action = key.action) {
            KeyAction.PlayPause -> send(PLAY_PAUSE, "Play / Pause", "Play or pause vacuum")
            KeyAction.Dock -> send("dock", "Dock", "Dock vacuum")
            is KeyAction.Routine -> shown[action.index].let { routine ->
                send(
                    ROUTINE_PREFIX + routine.id, Labels.widgetName(routine, routines),
                    "Start ${Labels.displayName(routine, routines)}", Labels.emoji(routine),
                )
            }
            KeyAction.Roborock -> zone(KeyTap.Roborock, KeyFace("Open the Roborock app"))
            KeyAction.OpenApp -> zone(KeyTap.OpenApp, KeyFace(standIn.orEmpty()))
        }
    })
}

@Composable
private fun KeyWidget(routines: List<RoutineEntry>, states: Map<String, WidgetState>, loggedIn: Boolean, appIntent: Intent) {
    val keys = widgetKeys(
        LocalSize.current.width.value, LocalSize.current.height.value, routines, states, loggedIn, System.currentTimeMillis(),
    )
    val zones = keys.zones.mapKeys { it.key.id }
    val card = keys.grid.spec(keys.zones.mapValues { it.value.face }) { keys.zones.getValue(it).description }
    KeyCard(card) { key ->
        when (val tap = zones.getValue(key.id).tap) {
            is KeyTap.Send -> sendAction(tap.target)
            KeyTap.Roborock -> actionStartAppIntent(appIntent)
            KeyTap.OpenApp -> actionStartActivity<MainActivity>()
        }
    }
}

private fun sendAction(target: String) = actionRunCallback<TapWidgetAction>(actionParametersOf(targetParameter to target))
