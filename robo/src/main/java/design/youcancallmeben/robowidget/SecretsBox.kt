package design.youcancallmeben.robowidget

import android.content.Context
import design.youcancallmeben.robowidget.core.Digests
import kotlinx.serialization.Serializable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import design.youcancallmeben.robowidget.core.Session
import design.youcancallmeben.robowidget.core.RoborockCloud
import design.youcancallmeben.widgetkit.SecretsFile

/**
 * Login secrets at rest: one JSON blob, AES-256-GCM, key in Android Keystore,
 * fresh IV each write, file in noBackupFilesDir. A blob that cannot be
 * decrypted is deleted and reported as "logged out" — never a crash.
 */
class SecretsBox(context: Context) {
    // The file name and key alias are what an installed app's login is stored under.
    private val file = SecretsFile(context, "secrets.dat", "robo_secrets", Contents.serializer())

    @Serializable
    private data class Contents(
        val installId: String,
        val session: Session? = null,
        val challenge: Challenge? = null,
    )

    @Serializable
    private data class Challenge(val email: String, val region: RoborockCloud.Region)
    private val sessionState = MutableStateFlow<Boolean?>(null)
    internal val sessionPresent = sessionState.asStateFlow()

    @Synchronized
    fun save(session: Session) {
        val existing = contents()
        write(Contents(existing?.installId ?: Digests.randomAlnum(22), session))
        sessionState.value = true
    }

    @Synchronized
    fun deviceIdentifier(): String {
        contents()?.let { return it.installId }
        val created = Contents(Digests.randomAlnum(22))
        write(created)
        return created.installId
    }

    @Synchronized
    internal fun readChallenge(email: String): RoborockCloud.Region? =
        contents()?.challenge?.takeIf { it.email == email }?.region

    @Synchronized
    internal fun writeChallenge(email: String, region: RoborockCloud.Region?) {
        val existing = contents()
        if (existing == null && region == null) return
        val current = existing ?: Contents(Digests.randomAlnum(22))
        write(current.copy(challenge = region?.let { Challenge(email, it) }))
    }

    @Synchronized
    fun load(): Session? {
        val session = try {
            contents()?.session
        } catch (_: java.io.IOException) {
            null
        } catch (_: java.security.GeneralSecurityException) {
            null
        } catch (_: java.security.ProviderException) {
            null
        }
        sessionState.value = session != null
        return session
    }

    @Synchronized
    fun clear() {
        contents()?.let { write(it.copy(session = null, challenge = null)) }
        sessionState.value = false
    }

    private fun write(contents: Contents) = file.write(contents)

    private fun contents(): Contents? = file.read()
}
