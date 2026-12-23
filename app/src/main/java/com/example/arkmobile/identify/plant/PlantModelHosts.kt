package com.example.arkmobile.identify.plant

import java.net.URI

/**
 * Download hosts for the pinned OpenPlants package.
 * Hugging Face and its CDN are accepted over HTTPS. Loopback HTTP is
 * accepted so a resume test can serve bytes locally. Every other host,
 * including a redirect target, is refused.
 */
internal object PlantModelHosts {

    fun allows(url: String): Boolean {
        val uri = runCatching { URI(url) }.getOrNull() ?: return false
        val host = uri.host?.lowercase() ?: return false
        val loopback = host == "localhost" || host == "127.0.0.1" || host == "::1"
        if (loopback) return uri.scheme == "http" || uri.scheme == "https"
        if (uri.scheme != "https") return false
        return host == "huggingface.co" ||
            host.endsWith(".huggingface.co") ||
            host == "hf.co" ||
            host.endsWith(".hf.co")
    }
}
