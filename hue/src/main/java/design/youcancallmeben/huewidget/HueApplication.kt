package design.youcancallmeben.huewidget

import design.youcancallmeben.widgetkit.KeyWidgetApp

/** What both flavors start with. Each adds its Bridge. */
open class HueApplication : KeyWidgetApp() {
    override fun onCreate() {
        super.onCreate()
        HueGraph.repaint = { repaintHue(this) }
        HueGraph.addWidget = ::pinWidget
    }

    override suspend fun repaintWidgets() = HueGraph.repaint()
}
