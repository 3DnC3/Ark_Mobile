package com.example.arkmobile.library

import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

data class VaultManual(
    /** Heading line from the search result, e.g. "FM 3-21.8: The Infantry Rifle Platoon and Squad". */
    val heading: String,
    /** Publication id for get_publication, e.g. "afdp_1_undated". */
    val id: String,
    /** Parenthesised metadata from the search result, e.g. "2019, active, Air Force, AFDP, 20 pages". */
    val metadata: String,
    /** Vault page URL, e.g. https://www.trex-arms.com/field-manual-vault/afdp-1-2019-06 */
    val vaultUrl: String,
) {
    val slug: String get() = vaultUrl.substringAfterLast('/')
}

data class VaultSearchPage(
    val total: Int,
    val manuals: List<VaultManual>,
)

data class VaultPublicationDetail(
    val heading: String,
    val id: String,
    val edition: String,
    val pdfUrl: String,
    val epubUrl: String,
    val vaultUrl: String,
    /** Exact EPUB size from HEAD, filled in by the caller; 0 when unknown. */
    val epubSizeBytes: Long = 0L,
    /** `.sha256` sidecar URL when the file host publishes one, else "". */
    val sha256Url: String = "",
) {
    val pdfFileName: String get() = pdfUrl.substringAfterLast('/')
    val epubFileName: String get() = epubUrl.substringAfterLast('/')
    val slug: String get() = vaultUrl.substringAfterLast('/')
}

/**
 * Client for the T.REX Arms Field Manual Vault MCP server
 * (https://vault.trex-arms.com/mcp). Stateless JSON-RPC over HTTP:
 * `search_vault` browses publications by category/filter (10 per page,
 * pages 1–50), `get_publication` returns edition details and PDF/EPUB
 * download links. Responses are formatted text; the parsers below are
 * pure and unit-tested against recorded responses.
 */
object FieldManualVault {

    const val MCP_URL = "https://vault.trex-arms.com/mcp"
    const val PAGE_SIZE = 10
    const val MAX_PAGE = 50

    /** The vault's six top-level library categories (MCP `category` filter values). */
    val categories: List<String> = listOf(
        "Doctrine & Field Manuals",
        "Technical & Equipment Manuals",
        "Histories & Studies",
        "Standards, Tests & Policy",
        "Training & Courses",
        "Declassified & Intelligence",
    )

    fun searchCategory(category: String, page: Int): VaultSearchPage {
        val text = callTool(
            "search_vault",
            JSONObject()
                .put("category", category)
                .put("page", page.coerceIn(1, MAX_PAGE)),
        )
        return parseSearchText(text)
    }

    fun getPublication(id: String): VaultPublicationDetail {
        val text = callTool("get_publication", JSONObject().put("id", id))
        return parsePublicationText(text)
            ?: throw IllegalStateException("The publication details could not be read.")
    }

    private fun callTool(name: String, arguments: JSONObject): String {
        val payload = JSONObject()
            .put("jsonrpc", "2.0")
            .put("id", 1)
            .put("method", "tools/call")
            .put("params", JSONObject().put("name", name).put("arguments", arguments))
        val connection = (URL(MCP_URL).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = 20_000
            readTimeout = 60_000
            requestMethod = "POST"
            doOutput = true
            setRequestProperty("Content-Type", "application/json")
            setRequestProperty("Accept", "application/json, text/event-stream")
            setRequestProperty("User-Agent", "ArkMobile/1.0")
        }
        try {
            connection.outputStream.use { it.write(payload.toString().toByteArray(Charsets.UTF_8)) }
            val code = connection.responseCode
            val body = (if (code in 200..299) connection.inputStream else connection.errorStream)
                ?.bufferedReader()?.use { it.readText() }.orEmpty()
            if (code !in 200..299) {
                throw IllegalStateException("The Field Manual Vault returned HTTP $code.")
            }
            return extractToolText(body)
        } finally {
            connection.disconnect()
        }
    }

    internal fun extractToolText(body: String): String {
        val dataLine = body.lineSequence()
            .filter { it.startsWith("data:") }
            .lastOrNull()
            ?.removePrefix("data:")
            ?.trim()
            ?: body.trim()
        val root = JSONObject(dataLine)
        val result = root.optJSONObject("result")
            ?: throw IllegalStateException(root.optJSONObject("error")?.optString("message") ?: "The Field Manual Vault request failed.")
        val content = result.optJSONArray("content")
        val text = content?.optJSONObject(0)?.optString("text").orEmpty()
        if (result.optBoolean("isError", false) && text.isNotBlank()) {
            throw IllegalStateException(text.take(300))
        }
        if (text.isBlank()) throw IllegalStateException("The Field Manual Vault returned no text.")
        return text
    }

    internal fun parseSearchText(text: String): VaultSearchPage {
        val total = Regex("""(\d[\d,]*)\s+publications match""")
            .find(text)?.groupValues?.get(1)?.replace(",", "")?.toIntOrNull() ?: 0
        val manuals = mutableListOf<VaultManual>()
        var heading: String? = null
        var id: String? = null
        var metadata = ""
        var vaultUrl: String? = null
        fun flush() {
            val h = heading
            val i = id
            val u = vaultUrl
            if (!h.isNullOrBlank() && !i.isNullOrBlank() && !u.isNullOrBlank()) {
                manuals += VaultManual(h, i, metadata, u)
            }
            heading = null
            id = null
            metadata = ""
            vaultUrl = null
        }
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            when {
                line.startsWith("## ") -> {
                    flush()
                    heading = line.removePrefix("## ").trim()
                }
                line.startsWith("id: ") -> {
                    val rest = line.removePrefix("id: ").trim()
                    id = rest.substringBefore(' ')
                    metadata = rest.substringAfter('(', "").substringBeforeLast(')').trim()
                }
                line.startsWith("https://www.trex-arms.com/field-manual-vault/") -> {
                    vaultUrl = line
                }
            }
        }
        flush()
        return VaultSearchPage(total, manuals)
    }

    internal fun parsePublicationText(text: String): VaultPublicationDetail? {
        var heading = ""
        var id = ""
        var edition = ""
        var pdfUrl = ""
        var epubUrl = ""
        var vaultUrl = ""
        for (rawLine in text.lineSequence()) {
            val line = rawLine.trim()
            when {
                line.startsWith("# ") && heading.isEmpty() -> heading = line.removePrefix("# ").trim()
                line.startsWith("id: ") && id.isEmpty() -> id = line.removePrefix("id: ").trim().substringBefore(' ')
                line.startsWith("Edition:") -> edition = line.removePrefix("Edition:").trim()
                line.startsWith("PDF:") -> pdfUrl = line.removePrefix("PDF:").trim()
                line.startsWith("EPUB:") -> epubUrl = line.removePrefix("EPUB:").trim()
                line.startsWith("Vault page:") -> vaultUrl = line.removePrefix("Vault page:").trim()
            }
        }
        if (id.isBlank() || pdfUrl.isBlank()) return null
        return VaultPublicationDetail(heading, id, edition, pdfUrl, epubUrl, vaultUrl)
    }
}
