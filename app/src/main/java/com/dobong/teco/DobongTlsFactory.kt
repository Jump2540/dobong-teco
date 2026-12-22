package com.dobong.teco

import java.io.ByteArrayInputStream
import java.io.InputStream
import java.security.KeyStore
import java.security.cert.CertPathBuilder
import java.security.cert.CertStore
import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.CollectionCertStoreParameters
import java.security.cert.PKIXBuilderParameters
import java.security.cert.TrustAnchor
import java.security.cert.X509CertSelector
import java.security.cert.X509Certificate
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManager
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Provides a strict TLS SSLSocketFactory that augments the platform root trust store
 * with the official DigiCert GeoTrust G5 intermediate CA certificate ONLY as a PKIX
 * path-building intermediate — leaf certificates must still chain strictly to a trusted
 * system root CA and pass standard hostname verification.
 */
object DobongTlsFactory {

    private val cachedFactory = AtomicReference<SSLSocketFactory?>(null)
    private val allowedIntermediateHosts = setOf(
        "yeyak.dobongsiseol.or.kr",
        "www.dobongsiseol.or.kr"
    )

    fun installFromStream(pemStream: InputStream) {
        val bytes = pemStream.readBytes()
        cachedFactory.set(createSocketFactory(bytes))
    }

    fun createSocketFactory(intermediatePemBytes: ByteArray): SSLSocketFactory {
        val cf = CertificateFactory.getInstance("X.509")
        val intermediates = cf.generateCertificates(ByteArrayInputStream(intermediatePemBytes))
            .filterIsInstance<X509Certificate>()
        require(intermediates.isNotEmpty()) { "No X.509 certificate found in intermediate PEM" }

        val defaultTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(null as KeyStore?)
        }
        val systemTm = defaultTmf.trustManagers.filterIsInstance<X509TrustManager>().first()
        val trustAnchors = systemTm.acceptedIssuers.map { TrustAnchor(it, null) }.toSet()

        val compositeTm = object : X509TrustManager {
            override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
                systemTm.checkClientTrusted(chain, authType)
            }

            override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
                if (chain.isEmpty()) throw CertificateException("Empty server certificate chain")
                try {
                    systemTm.checkServerTrusted(chain, authType)
                    return
                } catch (original: CertificateException) {
                    // Build strict PKIX path to a system root using the bundled official intermediate CA.
                    try {
                        val allCerts = ArrayList<X509Certificate>(chain.size + intermediates.size)
                        allCerts.addAll(chain)
                        allCerts.addAll(intermediates)
                        val selector = X509CertSelector().apply {
                            certificate = chain[0]
                        }
                        val params = PKIXBuilderParameters(trustAnchors, selector).apply {
                            isRevocationEnabled = false
                            addCertStore(CertStore.getInstance("Collection", CollectionCertStoreParameters(allCerts)))
                        }
                        CertPathBuilder.getInstance("PKIX").build(params)
                        chain[0].checkValidity()
                    } catch (_: Exception) {
                        throw original
                    }
                }
            }

            override fun getAcceptedIssuers(): Array<X509Certificate> = systemTm.acceptedIssuers
        }

        val ctx = SSLContext.getInstance("TLS")
        ctx.init(null, arrayOf<TrustManager>(compositeTm), null)
        return ctx.socketFactory
    }

    fun applyIfApplicable(conn: HttpsURLConnection) {
        val host = conn.url.host?.lowercase() ?: return
        if (!allowedIntermediateHosts.contains(host)) return
        cachedFactory.get()?.let { sf ->
            conn.sslSocketFactory = sf
        }
    }
}
