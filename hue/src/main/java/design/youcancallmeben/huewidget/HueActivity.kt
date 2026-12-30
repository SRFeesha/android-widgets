package design.youcancallmeben.huewidget

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import design.youcancallmeben.widgetkit.AppTheme

/** Launch extra: the [SceneKey.id] whose editor to open. */
const val EXTRA_PLACE = "place"

/** The app's one screen. */
class HueActivity : ComponentActivity() {
    private val model by lazy {
        val app = applicationContext
        ViewModelProvider(
            this,
            viewModelFactory {
                initializer {
                    HueViewModel(
                        createSavedStateHandle(), SessionStore(app), HueGraph.store(app),
                        gateway = { HueGraph.gateway }, connector = HueGraph.connector,
                        readRooms = {
                            refreshRooms(app)
                            scheduleRoomReads(app)
                        },
                        repaint = { HueGraph.repaint() },
                        now = { HueGraph.now() },
                        elapsed = { HueGraph.elapsed() },
                    )
                }
            },
        )[HueViewModel::class.java]
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Not again after rotation, or when the app is brought back from the recent apps.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) openPlace(intent)
        setContent { AppTheme { HueScreen(model) } }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openPlace(intent)
    }

    override fun onStart() {
        super.onStart()
        model.onOpen()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) model.onLeave()
    }

    private fun openPlace(intent: Intent) {
        intent.getStringExtra(EXTRA_PLACE)?.let(model::open)
    }
}
