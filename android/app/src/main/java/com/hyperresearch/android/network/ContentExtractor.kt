package com.hyperresearch.android.network

import android.content.Context
import com.hyperresearch.android.security.UntrustedSourceFence
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.URI

data class ExtractedDocument(
    val url: String,
    val title: String,
    val rawText: String,
    val wrappedForLlm: String,
    val detectedDoi: String?,
    val contentType: String
)

/**
 * Full-text extractor for Stage 3 Depth Investigation:
 * - SSRF / scheme validation (HTTP/HTTPS public hosts only)
 * - Jsoup HTML parser stripping nav/script/style boilerplate
 * - PdfBox-Android PDF text extractor
 * - Wraps every extracted external body via UntrustedSourceFence.wrapBody()
 */
class ContentExtractor(
    context: Context,
    private val httpClient: OkHttpClient
) {
    init {
        PDFBoxResourceLoader.init(context.applicationContext)
    }

    suspend fun fetchAndExtract(url: String, fallbackTitle: String = ""): ExtractedDocument? =
        withContext(Dispatchers.IO) {
            if (!isSafePublicHttpUrl(url)) return@withContext null

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "HyperresearchAndroid/0.13.3 (+https://github.com/jordan-gibbs/hyperresearch)")
                .build()

            runCatching {
                httpClient.newCall(request).execute().use { resp ->
                    if (!resp.isSuccessful) return@withContext null
                    val body = resp.body ?: return@withContext null
                    val contentType = resp.header("Content-Type").orEmpty().lowercase()
                    val bytes = body.bytes()
                    if (bytes.size > 12 * 1024 * 1024) return@withContext null

                    val isPdf = contentType.contains("application/pdf") ||
                        url.lowercase().endsWith(".pdf") ||
                        (bytes.size >= 4 && bytes[0] == '%'.code.toByte() && bytes[1] == 'P'.code.toByte())

                    val (title, rawText) = if (isPdf) {
                        extractPdfText(bytes, fallbackTitle)
                    } else {
                        extractHtmlText(bytes.toString(Charsets.UTF_8), url, fallbackTitle)
                    }

                    val trimmedText = rawText.take(24_000).trim()
                    if (trimmedText.isBlank()) return@withContext null

                    val doi = Regex("""10\.\d{4,9}/[-._;()/:A-Za-z0-9]+""").find(trimmedText)?.value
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

    private fun isSafePublicHttpUrl(rawUrl: String): Boolean {
        return runCatching {
            val uri = URI(rawUrl)
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val host = uri.host ?: return false
            val addr = InetAddress.getByName(host)
            !(addr.isLoopbackAddress || addr.isSiteLocalAddress || addr.isLinkLocalAddress || addr.isAnyLocalAddress)
        }.getOrDefault(false)
    }
}
