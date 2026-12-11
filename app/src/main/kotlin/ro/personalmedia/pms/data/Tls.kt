package ro.personalmedia.pms.data

import android.util.Base64
import java.net.InetAddress
import java.security.KeyStore
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Certificate handling for a server that signs its HTTPS with its own local authority.
 *
 * The system (and, through network_security_config, user-installed) authorities are always tried first.
 * Only when they refuse, an authority the person explicitly trusted inside the app is tried, and the chain
 * is still fully validated (signature, expiry) against it. Host name checks stay on (OkHttp default).
 */
object Tls {
    private fun defaultTm(ks: KeyStore?): X509TrustManager {
        val f = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        f.init(ks)
        return f.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    class Composite(private val primary: X509TrustManager, private val extra: X509TrustManager?) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = primary.checkClientTrusted(chain, authType)
        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
            try {
                primary.checkServerTrusted(chain, authType)
            } catch (e: CertificateException) {
                val x = extra ?: throw e
                try { x.checkServerTrusted(chain, authType) } catch (_: CertificateException) { throw e }
            }
        }
        override fun getAcceptedIssuers(): Array<X509Certificate> = primary.acceptedIssuers + (extra?.acceptedIssuers ?: emptyArray())
    }

    fun build(anchors: List<X509Certificate>): Pair<SSLSocketFactory, X509TrustManager> {
        val extra = if (anchors.isEmpty()) null else {
            val ks = KeyStore.getInstance(KeyStore.getDefaultType()).apply { load(null, null) }
            anchors.forEachIndexed { i, c -> ks.setCertificateEntry("pms-$i", c) }
            defaultTm(ks)
        }
        val tm = Composite(defaultTm(null), extra)
        val ctx = SSLContext.getInstance("TLS").apply { init(null, arrayOf<TrustManager>(tm), SecureRandom()) }
        return ctx.socketFactory to tm
    }

    fun parse(der: ByteArray): X509Certificate =
        CertificateFactory.getInstance("X.509").generateCertificate(der.inputStream()) as X509Certificate

    fun encode(c: X509Certificate): String = Base64.encodeToString(c.encoded, Base64.NO_WRAP)
    fun decode(s: String): X509Certificate = parse(Base64.decode(s, Base64.NO_WRAP))

    /** Colon separated SHA-256 of the certificate, the form people compare. */
    fun fingerprint(c: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(c.encoded).joinToString(":") { "%02X".format(it) }

    /**
     * Reads the chain a server presents without sending any request, only to show it to the person.
     * Nothing is trusted because of this call.
     */
    fun peekChain(host: String, port: Int): List<X509Certificate>? = try {
        val ctx = SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(object : X509TrustManager {
                override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
                override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
            }), SecureRandom())
        }
        (ctx.socketFactory.createSocket(host, port) as SSLSocket).use { s ->
            s.soTimeout = 8000
            s.startHandshake()
            s.session.peerCertificates.filterIsInstance<X509Certificate>()
        }
    } catch (_: Exception) {
        null
    }

    /** True for addresses that only exist on the home network, a VPN or this device. */
    fun isPrivateHost(host: String): Boolean {
        val h = host.trim('[', ']').lowercase()
        if (h == "localhost" || h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".home.arpa") || h.endsWith(".internal")) return true
        val isLiteral = h.contains(':') || h.matches(Regex("\\d{1,3}(\\.\\d{1,3}){3}"))
        if (!isLiteral) return !h.contains('.') // single-label names come from a local resolver
        return try {
            val a = InetAddress.getByName(h)
            val b = a.address
            a.isLoopbackAddress || a.isSiteLocalAddress || a.isLinkLocalAddress ||
                (b.size == 4 && (b[0].toInt() and 0xFF) == 100 && (b[1].toInt() and 0xC0) == 64) || // 100.64.0.0/10 (VPN)
                (b.size == 16 && (b[0].toInt() and 0xFE) == 0xFC) // fc00::/7
        } catch (_: Exception) {
            false
        }
    }
}
