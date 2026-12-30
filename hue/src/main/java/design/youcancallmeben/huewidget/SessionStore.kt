package design.youcancallmeben.huewidget

import android.content.Context
import design.youcancallmeben.huewidget.core.BridgeSession
import design.youcancallmeben.widgetkit.SecretsFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

internal interface SessionFile {
    fun read(): BridgeSession?
    fun write(session: BridgeSession)
    fun clear()
}

private class EncryptedSessionFile(context: Context) : SessionFile {
    private val file = SecretsFile(context.applicationContext, "bridge.dat", "hue_bridge", BridgeSession.serializer())
    override fun read() = file.read()
    override fun write(session: BridgeSession) = file.write(session)
    override fun clear() {
        file.clear()
    }
}

/** The Bridge login, encrypted. One that can't be read counts as none. */
class SessionStore internal constructor(private val file: SessionFile) {
    constructor(context: Context) : this(EncryptedSessionFile(context))

    suspend fun load(): BridgeSession? = locked { read() }

    suspend fun save(session: BridgeSession) = locked {
        file.write(session)
        revision.value++
    }

    suspend fun clear() = locked {
        file.clear()
        revision.value++
    }

    /** Only the address, and only while the stored login is still the one that found the Bridge there. */
    suspend fun saveHost(bridgeId: String, appKey: String, host: String) = locked {
        val stored = read() ?: return@locked
        if (stored.bridgeId == bridgeId && stored.appKey == appKey) file.write(stored.copy(host = host))
    }

    private fun read(): BridgeSession? = runCatching { file.read() }.getOrNull()

    private suspend fun <T> locked(action: () -> T): T = withContext(Dispatchers.IO) { synchronized(lock, action) }

    companion object {
        /** Shared by every instance, so checking and writing are one step. */
        private val lock = Any()
        private val revision = MutableStateFlow(0L)

        /** Advances after a credential save or clear. Moving a Bridge's address is not a new login. */
        val changes: StateFlow<Long> = revision.asStateFlow()
    }
}
