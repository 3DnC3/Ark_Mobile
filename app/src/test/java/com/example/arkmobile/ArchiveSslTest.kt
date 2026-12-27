package com.example.arkmobile

import org.junit.Test
import java.io.File
import java.net.URL
import java.security.KeyStore
import java.security.cert.X509Certificate
import java.util.Base64
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

class ArchiveSslTest {

    @Test
    fun generateTrustAnchorsPem() {
        val hosts = listOf(
            "https://opds.library.kiwix.org/catalog/v2/entries",
            "https://download.kiwix.org/zim/other/",
            "https://lb.download.kiwix.org/zim/other/trueprepper.com_en_all_2026-05.zim",
            "https://files.edibleplantdb.org/downloads/edibleplantdb.zim",
            "https://readyisonyou.com/library/list",
            "https://survivalcodex.com/pages/library",
            "https://thesurvivaluniversity.com/free-survival-guides-and-field-manuals/",
            "https://vault.trex-arms.com/mcp",
            "https://www.trex-arms.com/field-manual-vault/",
            "https://www.gutenberg.org/ebooks/43375.epub3.images",
            "https://archive.org/metadata/us-army-field-manuals",
            "https://api.github.com/repos/3DnC3/Ark_Mobile/contents/Repositories",
            "https://raw.githubusercontent.com/3DnC3/Ark_Mobile/main/README.md",
            "https://build-metadata.protomaps.dev/builds.json",
            "https://build.protomaps.com/",
            "https://elevation-tiles-prod.s3.amazonaws.com/skadi/",
            "https://huggingface.co/unsloth/Qwen3.5-0.8B-GGUF/resolve/main/config.json",
            "https://cdn-lfs.hf.co/",
            "https://github.com/midvash/bible-data/raw/main/versions/en/web/web.sqlite"
        )

        val uniqueCerts = linkedMapOf<String, X509Certificate>()

        // 1. Collect certs from JDK system TrustManager
        val tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        tmf.init(null as KeyStore?)
        for (tm in tmf.trustManagers) {
            if (tm is X509TrustManager) {
                for (cert in tm.acceptedIssuers) {
                    val dn = cert.subjectDN.name
                    if (dn.contains("ISRG") || dn.contains("Let's Encrypt") || dn.contains("Google") ||
                        dn.contains("GTS") || dn.contains("SSL.com") || dn.contains("Go Daddy") ||
                        dn.contains("Amazon") || dn.contains("Starfield") || dn.contains("GlobalSign")
                    ) {
                        uniqueCerts[dn] = cert
                    }
                }
            }
        }

        // 2. Collect certs from live server handshakes
        for (urlStr in hosts) {
            try {
                val conn = URL(urlStr).openConnection() as HttpsURLConnection
                conn.requestMethod = "HEAD"
                conn.connectTimeout = 10000
                conn.readTimeout = 10000
                conn.setRequestProperty("User-Agent", "ArkMobile/1.0")
                conn.instanceFollowRedirects = true
                conn.responseCode
                val certs = conn.serverCertificates
                for (cert in certs) {
                    if (cert is X509Certificate) {
                        uniqueCerts[cert.subjectDN.name] = cert
                    }
                }
                conn.disconnect()
            } catch (e: Exception) {
                println("Host check warning: $urlStr -> ${e.message}")
            }
        }

        println("Total trust anchor certs collected: ${uniqueCerts.size}")

        val pemBuilder = StringBuilder()
        val encoder = Base64.getMimeEncoder(64, "\n".toByteArray())
        for ((dn, cert) in uniqueCerts) {
            pemBuilder.append("# Subject: ").append(dn).append("\n")
            pemBuilder.append("# Issuer:  ").append(cert.issuerDN.name).append("\n")
            pemBuilder.append("-----BEGIN CERTIFICATE-----\n")
            pemBuilder.append(encoder.encodeToString(cert.encoded)).append("\n")
            pemBuilder.append("-----END CERTIFICATE-----\n\n")
        }

        val rawDir = File("src/main/res/raw")
        rawDir.mkdirs()
        val pemFile = File(rawDir, "archive_trust_anchors.pem")
        pemFile.writeText(pemBuilder.toString())
        println("Wrote ${pemFile.absolutePath} (${pemFile.length()} bytes)")
    }
}
