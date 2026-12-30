package design.youcancallmeben.robowidget

import androidx.glance.appwidget.updateAll
import design.youcancallmeben.widgetkit.KeyWidgetApp

class RoboApp : KeyWidgetApp() {
    override fun onCreate() {
        super.onCreate()
        Graph.init(this, FlavorModule.createBackend())
    }

    override suspend fun repaintWidgets() = RoboWidget().updateAll(this)
}
