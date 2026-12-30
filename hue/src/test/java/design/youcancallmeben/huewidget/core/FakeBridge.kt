package design.youcancallmeben.huewidget.core

import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okhttp3.tls.HandshakeCertificates
import okhttp3.tls.HeldCertificate
import org.junit.rules.ExternalResource
import java.net.InetAddress
import java.net.Socket
import java.net.SocketAddress
import java.security.MessageDigest
import javax.net.SocketFactory

const val KEY = "test-key"

/** A Bridge over TLS. Like the real one, its certificate names the Bridge ID, not its address. */
class FakeBridge : ExternalResource() {
    private val certificate = HeldCertificate.Builder().commonName("001788fffe000000").build()
    val fingerprint: String = MessageDigest.getInstance("SHA-256")
        .digest(certificate.certificate.encoded)
        .joinToString("") { "%02x".format(it) }
    val server = MockWebServer()

    /** Every request that reached the Bridge, as "METHOD /path". */
    val requests = mutableListOf<String>()
    val bodies = mutableListOf<String>()
    val keys = mutableListOf<String?>()
    private val replies = mutableMapOf<String, ArrayDeque<MockResponse>>()

    override fun before() {
        val tls = HandshakeCertificates.Builder().heldCertificate(certificate).build()
        server.useHttps(tls.sslSocketFactory(), false)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val line = "${request.method} ${request.path}"
                synchronized(requests) {
                    requests += line
                    bodies += request.body.readUtf8()
                    keys += request.getHeader("hue-application-key")
                }
                val queue = replies[line] ?: return MockResponse().setResponseCode(599)
                return if (queue.size > 1) queue.removeFirst() else queue.first()
            }
        }
        server.start()
    }

    override fun after() = server.shutdown()

    val host: String get() = "127.0.0.1:${server.port}"

    fun session(certSha256: String = fingerprint) = BridgeSession("001788fffe000000", host, KEY, certSha256)

    fun client(timeoutMillis: Long = 2_000) = BridgeClient(session(), timeoutMillis)

    fun on(line: String, vararg answers: MockResponse) {
        replies[line] = ArrayDeque(answers.toList())
    }

    fun count(method: String) = requests.count { it.startsWith("$method ") }

    fun body(line: String) = bodies[requests.indexOf(line)]
}

fun json(body: String, code: Int = 200): MockResponse =
    MockResponse().setResponseCode(code).setBody(body)

/** A CLIP v2 reply. */
fun v2(data: String = "", errors: String = "", code: Int = 200) =
    json("""{"errors":[$errors],"data":[$data]}""", code)

fun noReply(): MockResponse = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)

const val LIGHT = "/clip/v2/resource/grouped_light/g1"
const val SCHEDULES = "/api/$KEY/schedules"

fun light(on: Boolean) = v2("""{"id":"g1","type":"grouped_light","on":{"on":$on},"dimming":{"brightness":12.5}}""")

fun written() = v2("""{"rid":"g1","rtype":"grouped_light"}""")

fun schedules(vararg names: Pair<String, String>) =
    json(names.joinToString(",", "{", "}") { (id, name) -> """"$id":{"name":"$name"}""" })

fun deleted(id: String) = json("""[{"success":"/schedules/$id deleted"}]""")

fun created() = json("""[{"success":{"id":"9"}}]""")

fun v1Error(type: Int) = json("""[{"error":{"type":$type,"address":"/","description":"nope"}}]""")

class CountingSockets(private val beforeConnect: () -> Unit = {}) : SocketFactory() {

    @Volatile var created = 0
        private set

    override fun createSocket(): Socket = object : Socket() {
        override fun connect(endpoint: SocketAddress, timeout: Int) {
            beforeConnect()
            super.connect(endpoint, timeout)
        }
    }.also { created++ }
    override fun createSocket(host: String, port: Int): Socket = throw UnsupportedOperationException()
    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        throw UnsupportedOperationException()
    override fun createSocket(host: InetAddress, port: Int): Socket = throw UnsupportedOperationException()
    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        throw UnsupportedOperationException()
}
