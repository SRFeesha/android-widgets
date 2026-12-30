package design.youcancallmeben.huewidget

import android.content.Context

private class RealConnector(private val context: Context) : Connector {
    override suspend fun onWifi() = wifiSockets(context) != null
    override suspend fun search() = BridgeFinder(context).findAll()
    override suspend fun pair(host: String) = pairOnWifi(host) { wifiSockets(context) }
}

/** Puts the real Bridge in place. Nothing goes out until a tap or the app screen asks. */
class RealApplication : HueApplication() {
    override fun onCreate() {
        super.onCreate()
        val sessions = SessionStore(this)
        HueGraph.gateway = RealGateway(this, sessions::load, sessions::saveHost)
        HueGraph.connector = RealConnector(this)
    }
}
