package com.example.arkmobile.library

import android.content.Context
import com.example.arkmobile.R
import timber.log.Timber
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.net.UnknownHostException
import java.security.KeyStore
import java.security.cert.CertificateFactory
import java.security.cert.CertPathValidatorException
import java.security.cert.X509Certificate
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * Secure HTTPS networking helper for ARK archive downloads.
 * Enforces HTTPS, applies bundled CA trust anchors alongside the system trust store,
 * follows HTTP redirects securely without downgrading to plain HTTP, and formats
 * actionable error messages.
 */
object SecureNetwork {

    private const val TAG = "SecureNetwork"
    private const val DEFAULT_CONNECT_TIMEOUT_MS = 20_000
    private const val DEFAULT_READ_TIMEOUT_MS = 60_000

    @Volatile
    private var customSslSocketFactory: SSLSocketFactory? = null

    @Volatile
    private var customTrustManager: X509TrustManager? = null

    /**
     * Initializes bundled CA trust anchors from [R.raw.archive_trust_anchors].
     * Called automatically during app startup or on first download.
     */
    @Synchronized
    fun initialize(context: Context) {
        if (customSslSocketFactory != null) return
        try {
            val keyStore = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null, null)
            }

            // Load bundled certificates from raw resources
            val cf = CertificateFactory.getInstance("X.509")
            val rawStream: InputStream = context.resources.openRawResource(R.raw.archive_trust_anchors)
            rawStream.use { input ->
                val certificates = cf.generateCertificates(input)
                for ((index, cert) in certificates.withIndex()) {
                    if (cert is X509Certificate) {
                        val alias = cert.subjectDN?.name ?: "archive_anchor_$index"
                        keyStore.setCertificateEntry("anchor_$index", cert)
                    }
                }
            }

            // Load system trust store entries into keyStore as well
            val systemTmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(null as KeyStore?)
            }
            for (tm in systemTmf.trustManagers) {
                if (tm is X509TrustManager) {
                    for ((idx, cert) in tm.acceptedIssuers.withIndex()) {
                        keyStore.setCertificateEntry("sys_anchor_$idx", cert)
                    }
                }
            }

            val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
                init(keyStore)
            }

            var x509Tm: X509TrustManager? = null
            for (tm in tmf.trustManagers) {
                if (tm is X509TrustManager) {
                    x509Tm = tm
                    break
                }
            }

            val sslContext = SSLContext.getInstance("TLS").apply {
                init(null, tmf.trustManagers, null)
            }

            customTrustManager = x509Tm
            customSslSocketFactory = sslContext.socketFactory
            Timber.tag(TAG).i("Initialized SecureNetwork with bundled trust anchors.")
        } catch (e: Exception) {
            Timber.tag(TAG).e(e, "Failed to initialize custom trust anchors; relying on default system trust store.")
        }
    }

    /**
     * Configures an [HttpURLConnection] with custom [SSLSocketFactory] and default hostname verification.
     */
    fun configure(connection: HttpURLConnection) {
        if (connection is HttpsURLConnection) {
            customSslSocketFactory?.let { connection.sslSocketFactory = it }
            connection.hostnameVerifier = HttpsURLConnection.getDefaultHostnameVerifier()
        }
    }

    /**
     * Opens a secure [HttpURLConnection] for [urlStr], enforcing HTTPS and configuring SSL settings.
     */
    fun openConnection(
        urlStr: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
    ): HttpURLConnection {
        require(urlStr.startsWith("https://", ignoreCase = true)) {
            "Download blocked: '$urlStr' is not a secure HTTPS link."
        }
        val connection = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            instanceFollowRedirects = false
            for ((key, value) in headers) {
                setRequestProperty(key, value)
            }
        }
        configure(connection)
        return connection
    }

    /**
     * Executes an HTTP request following 301/302/303/307/308 redirects securely.
     * Guarantees that every redirect target remains an HTTPS URL and retains security configuration.
     */
    fun openWithRedirects(
        urlStr: String,
        method: String = "GET",
        headers: Map<String, String> = emptyMap(),
        connectTimeoutMs: Int = DEFAULT_CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = DEFAULT_READ_TIMEOUT_MS,
        maxRedirects: Int = 5,
    ): HttpURLConnection {
        var currentUrl = urlStr
        var currentMethod = method
        var redirectsRemaining = maxRedirects

        while (true) {
            require(currentUrl.startsWith("https://", ignoreCase = true)) {
                "Redirect blocked: '$currentUrl' is not a secure HTTPS link."
            }

            val connection = openConnection(
                urlStr = currentUrl,
                method = currentMethod,
                headers = headers,
                connectTimeoutMs = connectTimeoutMs,
                readTimeoutMs = readTimeoutMs,
            )

            val responseCode = try {
                connection.responseCode
            } catch (e: Exception) {
                connection.disconnect()
                throw e
            }

            if (responseCode in listOf(301, 302, 303, 307, 308) && redirectsRemaining > 0) {
                val location = connection.getHeaderField("Location")
                connection.disconnect()

                if (location.isNullOrBlank()) {
                    throw IllegalStateException("The server returned HTTP $responseCode redirect without a Location header.")
                }

                val resolvedUrl = URL(URL(currentUrl), location).toString()
                if (!resolvedUrl.startsWith("https://", ignoreCase = true)) {
                    throw IllegalStateException("Insecure redirect to non-HTTPS URL '$resolvedUrl' blocked.")
                }

                currentUrl = resolvedUrl
                redirectsRemaining--

                if (responseCode == 303) {
                    currentMethod = "GET"
                }
                continue
            }

            return connection
        }
    }

    /**
     * Diagnoses a network exception and returns a clear, actionable user message.
     */
    fun diagnoseError(sourceName: String, urlStr: String, error: Throwable): String {
        val host = runCatching { URL(urlStr).host }.getOrDefault(urlStr)
        val cause = findRootCause(error)

        Timber.tag(TAG).w(error, "Download error for %s (%s) on host %s", sourceName, urlStr, host)

        return when {
            cause is CertPathValidatorException ||
                cause is SSLHandshakeException ||
                cause is SSLPeerUnverifiedException ||
                (cause is SSLException && cause.message?.contains("trust anchor", ignoreCase = true) == true) -> {
                "SSL certificate validation failed for $host ($sourceName). Check your device's date and time settings."
            }
            cause is UnknownHostException -> {
                "Could not connect to $host ($sourceName). Check your internet connection."
            }
            cause is java.net.SocketTimeoutException -> {
                "Connection to $host ($sourceName) timed out. Tap Download to retry."
            }
            error.message?.isNotBlank() == true -> {
                "$sourceName download failed ($host): ${error.message}"
            }
            else -> {
                "$sourceName download failed from $host."
            }
        }
    }

    private fun findRootCause(throwable: Throwable): Throwable {
        var current = throwable
        while (current.cause != null && current.cause !== current) {
            val next = current.cause!!
            if (next is CertPathValidatorException || next is SSLHandshakeException || next is SSLPeerUnverifiedException) {
                return next
            }
            current = next
        }
        return current
    }
}
