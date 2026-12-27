package com.example.arkmobile.library

import timber.log.Timber
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URL
import java.net.UnknownHostException
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateNotYetValidException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/**
 * Names the archive and host when a download fails, and says whether another
 * try can succeed. Certificate checks stay with the platform.
 */
object DownloadErrors {

    private const val TAG = "DownloadErrors"

    enum class Kind {
        UNTRUSTED_OR_INCOMPLETE,
        EXPIRED,
        NOT_YET_VALID,
        HOSTNAME_MISMATCH,
        DNS,
        TIMEOUT,
        HANDSHAKE,
        CONNECTION,
    }

    data class Report(
        val message: String,
        val kind: Kind,
        val certificateFailure: Boolean,
        val host: String,
    )

    fun explain(sourceName: String, url: String, error: Throwable): Report {
        val host = hostOf(url)
        val kind = classify(error)
        val cause = causes(error).last()
        Timber.tag(TAG).w(
            error,
            "Download failed source=%s host=%s kind=%s cause=%s",
            sourceName,
            host,
            kind.name,
            cause.javaClass.name,
        )
        return Report(
            message = messageFor(sourceName, host, kind),
            kind = kind,
            certificateFailure = kind == Kind.UNTRUSTED_OR_INCOMPLETE ||
                kind == Kind.EXPIRED ||
                kind == Kind.NOT_YET_VALID ||
                kind == Kind.HOSTNAME_MISMATCH,
            host = host,
        )
    }

    fun isTransport(error: Throwable): Boolean =
        causes(error).any { cause ->
            cause is IOException ||
                cause is CertificateException ||
                cause is CertPathValidatorException
        }

    internal fun classify(error: Throwable): Kind {
        val chain = causes(error)
        if (chain.any { it is CertificateExpiredException }) return Kind.EXPIRED
        if (chain.any { it is CertificateNotYetValidException }) return Kind.NOT_YET_VALID
        if (chain.any { it is SSLPeerUnverifiedException }) return Kind.HOSTNAME_MISMATCH
        if (chain.any { it is CertPathValidatorException || trustAnchor(it) }) {
            return Kind.UNTRUSTED_OR_INCOMPLETE
        }
        if (chain.any { it is SSLHandshakeException }) return Kind.HANDSHAKE
        if (chain.any { it is UnknownHostException }) return Kind.DNS
        if (chain.any { it is SocketTimeoutException }) return Kind.TIMEOUT
        return Kind.CONNECTION
    }

    internal fun hostOf(url: String): String {
        val host = runCatching { URL(url).host }.getOrNull()?.trim().orEmpty()
        return host.ifEmpty { "unknown-host" }
    }

    internal fun messageFor(sourceName: String, host: String, kind: Kind): String {
        val who = "$host ($sourceName)"
        return when (kind) {
            Kind.UNTRUSTED_OR_INCOMPLETE ->
                "The certificate for $who is not trusted, or the server sent an incomplete chain. " +
                    "Check the device date and time. Trying again will not succeed until the clock " +
                    "or that certificate chain is fixed."
            Kind.EXPIRED ->
                "The certificate for $who has expired. Check the device date and time, then try the download again."
            Kind.NOT_YET_VALID ->
                "The certificate for $who is not valid yet. Check the device date and time, then try the download again."
            Kind.HOSTNAME_MISMATCH ->
                "The certificate for $who does not match that hostname. Trying again will not fix this."
            Kind.DNS ->
                "Could not find $who. Check the internet connection, then try the download again."
            Kind.TIMEOUT ->
                "The connection to $who timed out. Try the download again."
            Kind.HANDSHAKE ->
                "The secure connection to $who failed before the file started. Try the download again."
            Kind.CONNECTION ->
                "The connection to $who failed. Try the download again."
        }
    }

    private fun trustAnchor(error: Throwable): Boolean =
        error.message.orEmpty().contains("trust anchor", ignoreCase = true)

    private fun causes(error: Throwable): List<Throwable> {
        val list = ArrayList<Throwable>(4)
        var current: Throwable? = error
        val seen = HashSet<Throwable>()
        while (current != null && seen.add(current)) {
            list += current
            current = current.cause
        }
        return list
    }
}
