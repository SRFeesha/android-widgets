package design.youcancallmeben.huewidget.core

import android.annotation.SuppressLint
import okhttp3.OkHttpClient
import java.security.MessageDigest
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

/** The Bridge showed a certificate other than the one seen at pairing. */
internal class WrongCertificate : CertificateException()

/**
 * Trusts exactly one certificate, by SHA-256. A Bridge's certificate names the Bridge and not its
 * address, so the pin also stands in for the hostname check. Without a [pin] (pairing only) the
 * first certificate seen becomes the pin.
 */
@SuppressLint("CustomX509TrustManager")
internal class BridgeTrust(pin: String? = null) : X509TrustManager {
    @Volatile
    var pin: String? = pin
        private set

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        val seen = fingerprint(chain.firstOrNull() ?: throw WrongCertificate())
        synchronized(this) {
            if (pin == null) pin = seen
            if (seen != pin) throw WrongCertificate()
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        throw CertificateException()

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()

    /** Only for a client that talks to the Bridge and nothing else. */
    fun applyTo(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        val context = SSLContext.getInstance("TLS")
        context.init(null, arrayOf(this), null)
        return builder
            .sslSocketFactory(context.socketFactory, this)
            .hostnameVerifier { _, session ->
                session.peerCertificates.firstOrNull()?.let(::fingerprint) == pin
            }
    }

    private fun fingerprint(certificate: Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02x".format(it) }
}
