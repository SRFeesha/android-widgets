package design.youcancallmeben.widgetkit

import android.app.Application
import android.content.res.Configuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** What the drawing depends on. Colors are not here: the launcher fills those in. */
data class WidgetAppearance(val fontScale: Float, val densityDpi: Int) {
    companion object {
        fun from(config: Configuration) = WidgetAppearance(config.fontScale, config.densityDpi)
    }
}

/** An app with a [KeyCard] widget: it redraws the widget when text size or density change. */
abstract class KeyWidgetApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var state: MutableStateFlow<WidgetAppearance>
    val appearance: StateFlow<WidgetAppearance> get() = state.asStateFlow()

    protected abstract suspend fun repaintWidgets()

    override fun onCreate() {
        super.onCreate()
        state = MutableStateFlow(WidgetAppearance.from(resources.configuration))
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        val current = WidgetAppearance.from(newConfig)
        if (state.value == current) return
        state.value = current
        scope.launch { bestEffort { repaintWidgets() } }
    }
}
