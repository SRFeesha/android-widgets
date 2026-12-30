package design.youcancallmeben.huewidget

import design.youcancallmeben.huewidget.core.BridgeSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** The encrypted file, in memory. [onRead] runs between reading and returning. */
class MemorySessionFile(@Volatile var session: BridgeSession? = null) : SessionFile {
    @Volatile var onRead: () -> Unit = {}
    override fun read(): BridgeSession? = session.also { onRead() }
    @Volatile var onWrite: () -> Unit = {}
    override fun write(session: BridgeSession) { onWrite(); this.session = session }
    override fun clear() { session = null }
}

class SessionStoreTest {
    private val old = BridgeSession("ABC", "10.0.0.2", "key", "pin")
    private val file = MemorySessionFile(old)
    private val store = SessionStore(file)

    @Test fun changesTrackCredentialsAcrossStoreInstances() = runBlocking {
        val before = SessionStore.changes.value
        SessionStore(file).save(old.copy(appKey = "new key"))
        assertEquals(before + 1, SessionStore.changes.value)
        store.saveHost("ABC", "new key", "10.0.0.9")
        assertEquals(before + 1, SessionStore.changes.value)
        SessionStore(file).clear()
        assertEquals(before + 2, SessionStore.changes.value)
    }

    @Test fun aFailedSaveDoesNotPublishAChange() = runBlocking {
        val before = SessionStore.changes.value
        file.onWrite = { throw IOException("full") }
        val error = runCatching { store.save(old.copy(appKey = "new key")) }.exceptionOrNull()
        assertEquals(IOException::class.java, error?.javaClass)
        assertEquals(before, SessionStore.changes.value)
    }

    @Test fun saveHostChangesOnlyTheAddress() = runBlocking {
        store.saveHost("ABC", "key", "10.0.0.9")
        assertEquals(old.copy(host = "10.0.0.9"), store.load())
    }

    @Test fun saveHostLeavesAnotherPairingAlone() = runBlocking {
        store.saveHost("ABC", "older key", "10.0.0.9")
        store.saveHost("XYZ", "key", "10.0.0.9")
        assertEquals(old, store.load())
    }

    @Test fun saveHostDoesNotBringBackADisconnectedBridge() = runBlocking {
        store.clear()
        store.saveHost("ABC", "key", "10.0.0.9")
        assertNull(store.load())
    }

    @Test fun aPairingThatArrivesWhileTheAddressIsBeingStoredWins() = runBlocking {
        val newer = BridgeSession("ABC", "10.0.0.3", "new key", "new pin")
        val reading = CountDownLatch(1)
        file.onRead = {
            file.onRead = {}
            reading.countDown()
            Thread.sleep(200)
        }
        val moving = async(Dispatchers.IO) { store.saveHost("ABC", "key", "10.0.0.9") }
        reading.await(2, TimeUnit.SECONDS)
        // A second instance, as the app screen and a job each have their own.
        SessionStore(file).save(newer)
        moving.await()
        assertEquals(newer, file.session)
    }

    @Test fun unreadableDataMeansNotConnected() = runBlocking {
        file.onRead = { throw IOException("keystore busy") }
        assertNull(store.load())
        store.saveHost("ABC", "key", "10.0.0.9")
        assertEquals(old, file.session)
    }
}
