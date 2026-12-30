package design.youcancallmeben.huewidget

/** Puts the pretend Bridge in place before any job or screen runs. */
class DemoApplication : HueApplication() {
    override fun onCreate() {
        super.onCreate()
        HueGraph.gateway = DemoGateway()
        HueGraph.connector = DemoConnector()
        HueGraph.timerSeconds = 30
    }
}
