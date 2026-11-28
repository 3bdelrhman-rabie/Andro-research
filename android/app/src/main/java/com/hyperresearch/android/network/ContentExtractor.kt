package com.hyperresearch.android.network

import android.content.Context
import com.hyperresearch.android.data.settings.AppSettings
import com.hyperresearch.android.security.UntrustedSourceFence
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.Inet6Address
import java.net.InetAddress
import java.net.URI

data class ExtractedDocument(
    val url: String,
    val title: String,
    val rawText: String,
    val wrappedForLlm: String,
    val detectedDoi: String?,
    val contentType: String,
    val oaUrl: String? = null,
    val oaSource: String? = null,
    val oaVersion: String? = null,
    val oaRecoveryKind: String? = null
)

/**
 * Full-text extractor for Stage 3 Depth Investigation & MCP `fetch_url`:
 * - Multi-hop manual redirect validation (`followRedirects=false`, re-checking SSRF on every hop up to 5)
 * - Streaming 12 MB cap so oversized responses cannot OOM Android devices
 * - Meta-tag + body DOI + arXiv ID extraction (`citation_doi`, `dc.identifier`, `arXiv:...`)
 * - Jsoup HTML parser stripping boilerplate
 * - PdfBox-Android PDF text extractor
 * - Automatic Open-Access recovery/rescue via Unpaywall -> Europe PMC (JATS XML) -> CORE
 * - Wraps every extracted external body via `<untrusted-source>`
 */
class ContentExtractor(
    context: Context,
    private val httpClient: OkHttpClient
) {
    private val noRedirectClient: OkHttpClient = httpClient.newBuilder()
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    private val oaRecoveryClient = OaRecoveryClient(httpClient)

    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    companion object {
        const val MAX_DOWNLOAD_BYTES = 12 * 1024 * 1024
        private const val MAX_REDIRECT_HOPS = 5

        private val BODY_DOI_RE = Regex("""\bDOI[:\s]+(10\.\d{4,9}/[-._;()/:A-Za-z0-9]+)""", RegexOption.IGNORE_CASE)
        private val RAW_DOI_RE = Regex("""\b(10\.\d{4,9}/[-._;()/:A-Za-z0-9]+)""")
        private val ARXIV_URL_RE = Regex("""arxiv\.org/(?:abs|pdf)/(\d{4}\.\d{4,5}(?:v\d+)?)""", RegexOption.IGNORE_CASE)

        fun isSafePublicHttpUrl(rawUrl: String): Boolean {
            return runCatching {
                val uri = URI(rawUrl)
                val scheme = uri.scheme?.lowercase() ?: return false
                if (scheme != "http" && scheme != "https") return false
                if (!uri.userInfo.isNullOrBlank()) return false
                val host = uri.host ?: return false
                val cleanHost = host.trim('[', ']')
                if (!cleanHost.contains('.') && !cleanHost.contains(':')) return false
                val addresses = InetAddress.getAllByName(cleanHost)
                if (addresses.isEmpty()) return false
                addresses.all { addr -> isPublicAddress(addr) }
            }.getOrDefault(false)
        }

        private fun isPublicAddress(addr: InetAddress): Boolean {
            if (addr.isLoopbackAddress ||
                addr.isSiteLocalAddress ||
                addr.isLinkLocalAddress ||
                addr.isAnyLocalAddress ||
                addr.isMulticastAddress
            ) return false

            val raw = addr.address
            if (raw.size == 4) {
                val b0 = raw[0].toInt() and 0xFF
                val b1 = raw[1].toInt() and 0xFF
                if (b0 == 0 || b0 == 10 || b0 == 127) return false
                if (b0 == 100 && b1 in 64..127) return false // CGNAT 100.64.0.0/10
                if (b0 == 169 && b1 == 254) return false     // Link-local 169.254.0.0/16
                if (b0 == 172 && b1 in 16..31) return false  // RFC1918
                if (b0 == 192 && b1 == 168) return false     // RFC1918
            } else if (addr is Inet6Address) {
                val b0 = raw[0].toInt() and 0xFF
                // Unique-local fc00::/7
                if ((b0 and 0xFE) == 0xFC) return false
                // 6to4 2002::/16 embedding a private IPv4
                if (b0 == 0x20 && (raw[1].toInt() and 0xFF) == 0x02 && raw.size >= 6) {
                    val embedded = InetAddress.getByAddress(raw.copyOfRange(2, 6))
                    if (!isPublicAddress(embedded)) return false
                }
            }
            return true
        }

        fun executeSafeHttpGet(
            baseClient: OkHttpClient,
            initialUrl: String,
            extraHeaders: Map<String, String> = emptyMap()
        ): Response? {
            val noRedir = baseClient.newBuilder()
                .followRedirects(false)
                .followSslRedirects(false)
                .build()
            var currentUrl = initialUrl
            repeat(MAX_REDIRECT_HOPS + 1) {
                if (!isSafePublicHttpUrl(currentUrl)) return null
                val reqBuilder = Request.Builder()
                    .url(currentUrl)
                    .header("User-Agent", "HyperresearchAndroid/0.13.3 (+https://github.com/jordan-gibbs/hyperresearch)")
                extraHeaders.forEach { (k, v) -> reqBuilder.header(k, v) }
                val resp = noRedir.newCall(reqBuilder.build()).execute()
                if (resp.code in listOf(301, 302, 303, 307, 308)) {
                    val location = resp.header("Location")
                    resp.close()
                    if (location.isNullOrBlank()) return null
                    val resolved = runCatching { URI(currentUrl).resolve(location).toString() }.getOrNull()
                        ?: return null
                    currentUrl = resolved
                } else {
                    return resp
                }
            }
            return null
        }

        fun extractDoi(url: String, html: String?, plainText: String?): String? {
            ARXIV_URL_RE.find(url)?.groupValues?.getOrNull(1)?.let { return "arXiv:$it" }
            RAW_DOI_RE.find(url)?.groupValues?.getOrNull(1)?.let { return it.trimEnd('.', ',', ')', ';') }
            if (!html.isNullOrBlank()) {
                val doc = runCatching { Jsoup.parse(html) }.getOrNull()
                if (doc != null) {
                    for (selector in listOf(
                        "meta[name=citation_doi]",
                        "meta[name=dc.identifier]",
                        "meta[name=DC.Identifier]",
                        "meta[property=citation_doi]"
                    )) {
                        val content = doc.selectFirst(selector)?.attr("content")?.trim().orEmpty()
                        RAW_DOI_RE.find(content)?.groupValues?.getOrNull(1)?.let {
                            return it.trimEnd('.', ',', ')', ';')
                        }
                    }
                }
            }
            if (!plainText.isNullOrBlank()) {
                BODY_DOI_RE.find(plainText.take(8000))?.groupValues?.getOrNull(1)?.let {
                    return it.trimEnd('.', ',', ')', ';')
                }
            }
            return null
        }
    }

    suspend fun fetchAndExtract(
        url: String,
        fallbackTitle: String = "",
        knownDoi: String? = null,
        settings: AppSettings? = null
    ): ExtractedDocument? = withContext(Dispatchers.IO) {
        if (!isSafePublicHttpUrl(url)) return@withContext null

        val direct = fetchDirect(url, fallbackTitle, knownDoi)
        val effectiveDoi = knownDoi ?: direct?.detectedDoi ?: extractDoi(url, null, null)

        // Case 1: Blocked / failed HTTP fetch -> attempt OA rescue if DOI is known
        if (direct == null) {
            if (!effectiveDoi.isNullOrBlank()) {
                val rescued = oaRecoveryClient.recoverOrRescue(
                    doi = effectiveDoi,
                    originalUrl = url,
                    originalTitle = fallbackTitle,
                    existingChars = 0,
                    politeEmail = settings?.academicPoliteEmail.orEmpty(),
                    coreApiKey = settings?.coreApiKey.orEmpty(),
                    blockedReason = "Source URL blocked or unreachable",
                    fetchCandidate = { loc -> fetchCandidatePair(loc.url, fallbackTitle) }
                )
                if (rescued != null) {
                    val trimmed = rescued.bodyMarkdown.take(36_000).trim()
                    val wrapped = UntrustedSourceFence.wrapBody(trimmed, url)
                    return@withContext ExtractedDocument(
                        url = url,
                        title = rescued.title,
                        rawText = trimmed,
                        wrappedForLlm = wrapped,
                        detectedDoi = effectiveDoi,
                        contentType = "text/markdown",
                        oaUrl = rescued.location.url,
                        oaSource = rescued.location.resolver,
                        oaVersion = rescued.location.version,
                        oaRecoveryKind = rescued.recoveryKind
                    )
                }
            }
            return@withContext null
        }

        // Case 2: Thin abstract / paywall landing page with DOI -> attempt OA full-text substitution
        if (!effectiveDoi.isNullOrBlank() &&
            OaRecoveryClient.needsOaRecovery(direct.rawText, direct.contentType)
        ) {
            val substituted = oaRecoveryClient.recoverOrRescue(
                doi = effectiveDoi,
                originalUrl = url,
                originalTitle = direct.title,
                existingChars = direct.rawText.length,
                politeEmail = settings?.academicPoliteEmail.orEmpty(),
                coreApiKey = settings?.coreApiKey.orEmpty(),
                blockedReason = null,
                fetchCandidate = { loc -> fetchCandidatePair(loc.url, direct.title) }
            )
            if (substituted != null) {
                val trimmed = substituted.bodyMarkdown.take(36_000).trim()
                val wrapped = if (UntrustedSourceFence.isUntrusted(url, "source")) {
                    UntrustedSourceFence.wrapBody(trimmed, url)
                } else trimmed
                return@withContext direct.copy(
                    title = substituted.title,
                    rawText = trimmed,
                    wrappedForLlm = wrapped,
                    detectedDoi = effectiveDoi,
                    oaUrl = substituted.location.url,
                    oaSource = substituted.location.resolver,
                    oaVersion = substituted.location.version,
                    oaRecoveryKind = substituted.recoveryKind
                )
            }
        }

        direct
    }

    private fun fetchCandidatePair(candidateUrl: String, fallbackTitle: String): Pair<String, String>? {
        val doc = fetchDirect(candidateUrl, fallbackTitle, null) ?: return null
        return doc.title to doc.rawText
    }

    private fun fetchDirect(url: String, fallbackTitle: String, knownDoi: String?): ExtractedDocument? {
        return runCatching {
            val resp = executeSafeHttpGet(noRedirectClient, url) ?: return null
            resp.use {
                if (!it.isSuccessful) return null
                val body = it.body ?: return null
                val contentLength = body.contentLength()
                if (contentLength > MAX_DOWNLOAD_BYTES) return null
                val bytes = readBoundedBytes(body.byteStream(), MAX_DOWNLOAD_BYTES) ?: return null
                if (bytes.isEmpty()) return null

                val contentType = it.header("Content-Type").orEmpty().lowercase()
                val isPdf = contentType.contains("application/pdf") ||
                    url.lowercase().endsWith(".pdf") ||
                    (bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte())

                val htmlStr = if (!isPdf) bytes.toString(Charsets.UTF_8) else null
                val (title, rawText) = if (isPdf) {
                    extractPdfText(bytes, fallbackTitle)
                } else {
                    extractHtmlText(htmlStr.orEmpty(), url, fallbackTitle)
                }

                val trimmedText = rawText.take(32_000).trim()
                if (trimmedText.isBlank()) return null

                val doi = knownDoi ?: extractDoi(url, htmlStr, trimmedText)
                val wrapped = if (UntrustedSourceFence.isUntrusted(url, "source")) {
                    UntrustedSourceFence.wrapBody(trimmedText, url)
                } else {
                    trimmedText
                }

                ExtractedDocument(
                    url = url,
                    title = title.ifBlank { fallbackTitle },
                    rawText = trimmedText,
                    wrappedForLlm = wrapped,
                    detectedDoi = doi,
                    contentType = if (isPdf) "application/pdf" else "text/html"
                )
            }
        }.getOrNull()
    }

    private fun readBoundedBytes(stream: java.io.InputStream, maxBytes: Int): ByteArray? {
        val buffer = ByteArray(8192)
        val out = ByteArrayOutputStream()
        var total = 0
        while (true) {
            val read = stream.read(buffer)
            if (read == -1) break
            total += read
            if (total > maxBytes) return null
            out.write(buffer, 0, read)
        }
        return out.toByteArray()
    }

    private fun extractHtmlText(html: String, baseUrl: String, fallbackTitle: String): Pair<String, String> {
        val doc = Jsoup.parse(html, baseUrl)
        doc.select("script, style, nav, footer, header, noscript, aside, iframe").remove()
        val title = doc.title().ifBlank {
            doc.selectFirst("h1")?.text().orEmpty()
        }.ifBlank { fallbackTitle }
        val mainElement = doc.selectFirst("article, main, [role=main]") ?: doc.body()
        val text = mainElement?.text().orEmpty().replace(Regex("""\s+"""), " ").trim()
        return title to text
    }

    private fun extractPdfText(pdfBytes: ByteArray, fallbackTitle: String): Pair<String, String> {
        return PDDocument.load(ByteArrayInputStream(pdfBytes)).use { document ->
            val title = document.documentInformation?.title?.takeIf { it.isNotBlank() } ?: fallbackTitle
            val stripper = PDFTextStripper().apply {
                startPage = 1
                endPage = minOf(document.numberOfPages, 25)
            }
            val text = stripper.getText(document).replace(Regex("""\s+"""), " ").trim()
            title to text
        }
    }
}
