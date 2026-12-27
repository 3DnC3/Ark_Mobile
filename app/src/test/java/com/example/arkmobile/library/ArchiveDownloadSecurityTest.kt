package com.example.arkmobile.library

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import java.security.MessageDigest
import java.security.cert.CertPathValidatorException
import java.security.cert.CertificateExpiredException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

class ArchiveDownloadSecurityTest {

    @Test
    fun trustFileContainsOnlyTheFivePublicRoots() {
        val pem = pemFile()
        val text = pem.readText()
        assertFalse(text.contains("#"))
        assertFalse(text.contains("\uFEFF"))
        val certificates = pem.inputStream().use { input ->
            CertificateFactory.getInstance("X.509").generateCertificates(input)
        }
        assertEquals(5, certificates.size)
        val fingerprints = certificates.map { certificate ->
            val x509 = certificate as X509Certificate
            assertTrue(x509.basicConstraints >= 0)
            assertEquals(x509.subjectX500Principal, x509.issuerX500Principal)
            sha256(x509)
        }.toSet()
        assertEquals(EXPECTED_ROOTS, fingerprints)
    }

    @Test
    fun explainsAnUntrustedOrIncompleteChain() {
        val cause = CertPathValidatorException("Trust anchor for certification path not found")
        val error = SSLHandshakeException("handshake failed").apply { initCause(cause) }
        val report = DownloadErrors.explain("ask.ifas.ufl.edu guide", "https://ask.ifas.ufl.edu/guide.pdf", error)
        assertEquals(DownloadErrors.Kind.UNTRUSTED_OR_INCOMPLETE, report.kind)
        assertTrue(report.certificateFailure)
        assertEquals("ask.ifas.ufl.edu", report.host)
        assertTrue(report.message.contains("ask.ifas.ufl.edu guide"))
        assertTrue(report.message.contains("not trusted"))
        assertTrue(report.message.contains("incomplete chain"))
        assertTrue(report.message.contains("will not succeed"))
    }

    @Test
    fun explainsAnExpiredCertificate() {
        val error = SSLHandshakeException("expired").apply {
            initCause(CertificateExpiredException("not after"))
        }
        val report = DownloadErrors.explain("field manual", "https://example.edu/manual.pdf", error)
        assertEquals(DownloadErrors.Kind.EXPIRED, report.kind)
        assertTrue(report.certificateFailure)
        assertTrue(report.message.contains("has expired"))
        assertTrue(report.message.contains("try the download again"))
    }

    @Test
    fun explainsAHostnameMismatch() {
        val report = DownloadErrors.explain(
            "archive",
            "https://files.example.edu/item.zim",
            SSLPeerUnverifiedException("Hostname files.example.edu not verified"),
        )
        assertEquals(DownloadErrors.Kind.HOSTNAME_MISMATCH, report.kind)
        assertTrue(report.certificateFailure)
        assertTrue(report.message.contains("does not match"))
        assertTrue(report.message.contains("will not fix"))
    }

    @Test
    fun explainsDnsAndTimeoutAsRetryableConnectionFailures() {
        val missing = DownloadErrors.explain(
            "Kiwix catalog",
            "https://opds.library.kiwix.org/catalog",
            UnknownHostException("opds.library.kiwix.org"),
        )
        assertEquals(DownloadErrors.Kind.DNS, missing.kind)
        assertFalse(missing.certificateFailure)
        assertTrue(missing.message.contains("try the download again"))

        val timedOut = DownloadErrors.explain(
            "answer model",
            "https://huggingface.co/model.gguf",
            SocketTimeoutException("read timed out"),
        )
        assertEquals(DownloadErrors.Kind.TIMEOUT, timedOut.kind)
        assertFalse(timedOut.certificateFailure)
        assertTrue(timedOut.message.contains("timed out"))
        assertTrue(timedOut.message.contains("answer model"))
    }

    @Test
    fun httpStatusTextIsNotTreatedAsATransportFailure() {
        val error = IllegalStateException("The download server returned HTTP 404.")
        assertFalse(DownloadErrors.isTransport(error))
        val report = DownloadErrors.explain("manual.pdf", "https://example.edu/manual.pdf", error)
        assertEquals(DownloadErrors.Kind.CONNECTION, report.kind)
        assertFalse(report.certificateFailure)
    }

    private fun pemFile(): File {
        val candidates = listOf(
            File("src/main/res/raw/archive_trust_anchors.pem"),
            File("app/src/main/res/raw/archive_trust_anchors.pem"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("archive_trust_anchors.pem not found from ${File(".").absolutePath}")
    }

    private fun sha256(certificate: X509Certificate): String =
        MessageDigest.getInstance("SHA-256").digest(certificate.encoded)
            .joinToString("") { "%02X".format(it) }

    private companion object {
        val EXPECTED_ROOTS = setOf(
            "371A00DC0533B3721A7EEB40E8419E70799D2B0A0F2C1D80693165F7CEC4AD75",
            "4FA3126D8D3A11D1C4855A4F807CBAD6CF919D3A5A88B03BEA2C6372D93C40C9",
            "7BB647A62AEEAC88BF257AA522D01FFEA395E0AB45C73F93F65654EC38F25A06",
            "C32FFD9F46F936D16C3673990959434B9AD60AAFBB9E7CF33654F144CC1BA143",
            "8FAF7D2E2CB4709BB8E0B33666BF75A5DD45B5DE480F8EA8D4BFE6BEBC17F2ED",
        )
    }
}
