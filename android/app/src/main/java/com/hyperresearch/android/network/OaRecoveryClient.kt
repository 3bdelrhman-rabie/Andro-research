package com.hyperresearch.android.network

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets

data class OaLocation(
    val url: String,
    val resolver: String, // "unpaywall" | "europepmc" | "core"
    val kind: String,     // "pdf" | "jats" | "coretext" | "page"
    val version: String? = null,
    val license: String? = null,
    val hostType: String? = null
)

data class OaRecoveredContent(
    val title: String,
    val bodyMarkdown: String,
    val location: OaLocation,
    val recoveryKind: String, // "substituted" | "rescued"
    val noticeBanner: String
)

/**
 * Exact Kotlin port of hyperresearch `core/oa.py`:
 * Open-access full-text recovery via Unpaywall -> Europe PMC (JATS fullTextXML) -> CORE v3.
 *
 * Invariants:
 * 1. Recovery can never fail a fetch (every failure softly returns null).
 * 2. Never shrinks a document (must exceed existing text length AND `minFullTextChars`).
 * 3. Every URL returned by third-party APIs passes strict SSRF `isSafePublicHttpUrl`.
 * 4. Loud markdown blockquote disclosure banner + structured provenance fields.
 */
class OaRecoveryClient(
    private val safeClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    companion object {
        const val MIN_FULL_TEXT_CHARS = 6000
        const val MAX_ATTEMPTS = 5
        private const val UNPAYWALL_BASE = "https://api.unpaywall.org/v2"
        private const val EPMC_BASE = "https://www.ebi.ac.uk/europepmc/webservices/rest"
        private const val CORE_SEARCH_BASE = "https://api.core.ac.uk/v3/search/works"
        private const val CORE_WORK_BASE = "https://api.core.ac.uk/v3/works"

        private val VERSION_RANK = mapOf(
            "publishedVersion" to 0,
            "acceptedVersion" to 1,
            "submittedVersion" to 2
        )

        private val PAYWALL_PHRASES = listOf(
            "purchase pdf",
            "buy this article",
            "purchase this article",
            "rent this article",
            "purchase access",
            "subscribe to access",
            "sign in to continue reading",
            "access through your institution",
            "get access to the full"
        )

        private val JATS_DROP_TAGS = setOf(
            "xref", "label", "table-wrap-foot", "fn", "graphic", "media"
        )

        private val VERSION_PROSE = mapOf(
            "publishedVersion" to "the published version of record",
            "acceptedVersion" to "the accepted manuscript — peer-reviewed but not publisher-formatted, so pagination and final wording may differ from the version of record",
            "submittedVersion" to "the submitted preprint — NOT peer reviewed, and it may differ substantially from the published paper"
        )

        fun needsOaRecovery(rawText: String, contentType: String?): Boolean {
            if (contentType == "application/pdf") return false
            if (rawText.length < MIN_FULL_TEXT_CHARS) return true
            val lowered = rawText.lowercase()
            return PAYWALL_PHRASES.any { lowered.contains(it) }
        }

        fun recoveryNotice(
            loc: OaLocation,
            originalUrl: String,
            originalChars: Int,
            blockedReason: String? = null
        ): String {
            val what = VERSION_PROSE[loc.version.orEmpty()] ?: "an open-access copy of unrecorded version"
            val lines = mutableListOf<String>()
            if (!blockedReason.isNullOrBlank()) {
                val flatReason = blockedReason.replace(Regex("""\s+"""), " ").trim().take(160)
                lines += "> [!] **Recovered from an open-access copy. The source URL was never read.**"
                lines += "> $originalUrl could not be retrieved ($flatReason)."
                lines += "> Everything below — including the title and author metadata — is **$what**, retrieved from <${loc.url}> via ${loc.resolver}. NOTHING in this note came from the source URL."
            } else {
                lines += "> [!] **Open-access full text substituted.**"
                lines += "> The body below is **$what**, retrieved from <${loc.url}> via ${loc.resolver}."
                lines += "> It is NOT the content of $originalUrl, which returned only $originalChars characters (an abstract or paywall page)."
            }
            if (!loc.license.isNullOrBlank()) {
                lines += "> Licence reported by ${loc.resolver}: `${loc.license}`."
            }
            if (loc.version != "publishedVersion") {
                lines += "> **Quote this source with care** — check any direct quotation against the version of record before it reaches a report."
            }
            return lines.joinToString("\n") + "\n"
        }

        /**
         * Convert Europe PMC JATS fullTextXML to clean Markdown while preserving element tails
         * and dropping cross-reference/label/caption clutter (`_JATS_DROP`).
         */
        fun jatsToMarkdown(xmlText: String): String? {
            if (xmlText.isBlank()) return null
            return runCatching {
                val factory = XmlPullParserFactory.newInstance()
                val parser = factory.newPullParser()
                parser.setInput(StringReader(xmlText))

                val out = mutableListOf<String>()
                val stack = ArrayDeque<String>()
                var dropDepth = 0
                var inFrontTitle = false
                var inAbstract = false
                var inBody = false
                var sectionDepth = 2
                var captureBlockTag: String? = null
                val blockBuf = StringBuilder()

                fun flushBlock(prefix: String = "", suffix: String = "") {
                    val clean = blockBuf.toString().replace(Regex("""\s+"""), " ").trim()
                    blockBuf.clear()
                    if (clean.isNotEmpty()) {
                        out.add("$prefix$clean$suffix")
                    }
                }

                var event = parser.eventType
                while (event != XmlPullParser.END_DOCUMENT) {
                    when (event) {
                        XmlPullParser.START_TAG -> {
                            val tag = parser.name
                            stack.addLast(tag)
                            if (tag in JATS_DROP_TAGS) {
                                dropDepth++
                            } else if (dropDepth == 0) {
                                when {
                                    tag == "article-title" && "front" in stack -> {
                                        inFrontTitle = true
                                        captureBlockTag = "article-title"
                                        blockBuf.clear()
                                    }
                                    tag == "abstract" && "front" in stack -> {
                                        inAbstract = true
                                        out.add("## Abstract")
                                    }
                                    tag == "body" -> {
                                        inBody = true
                                        sectionDepth = 2
                                    }
                                    inBody && tag == "sec" -> {
                                        sectionDepth++
                                    }
                                    tag == "title" && inBody && captureBlockTag == null -> {
                                        captureBlockTag = "sec-title"
                                        blockBuf.clear()
                                    }
                                    (tag == "p" || tag == "disp-quote" || tag == "list-item") &&
                                        (inBody || inAbstract) && captureBlockTag == null -> {
                                        captureBlockTag = tag
                                        blockBuf.clear()
                                    }
                                }
                            }
                        }

                        XmlPullParser.TEXT -> {
                            if (dropDepth == 0 && captureBlockTag != null) {
                                blockBuf.append(parser.text.orEmpty())
                            }
                        }

                        XmlPullParser.END_TAG -> {
                            val tag = parser.name
                            if (tag in JATS_DROP_TAGS && dropDepth > 0) {
                                dropDepth--
                            } else if (dropDepth == 0) {
                                when (tag) {
                                    "article-title" -> if (inFrontTitle && captureBlockTag == "article-title") {
                                        flushBlock(prefix = "# ")
                                        inFrontTitle = false
                                        captureBlockTag = null
                                    }
                                    "abstract" -> inAbstract = false
                                    "body" -> inBody = false
                                    "sec" -> if (inBody && sectionDepth > 2) sectionDepth--
                                    "title" -> if (captureBlockTag == "sec-title") {
                                        val hashes = "#".repeat(sectionDepth.coerceIn(2, 6))
                                        flushBlock(prefix = "$hashes ")
                                        captureBlockTag = null
                                    }
                                    "p", "disp-quote" -> if (captureBlockTag == tag) {
                                        flushBlock()
                                        captureBlockTag = null
                                    }
                                    "list-item" -> if (captureBlockTag == "list-item") {
                                        flushBlock(prefix = "- ")
                                        captureBlockTag = null
                                    }
                                }
                            }
                            if (stack.isNotEmpty()) stack.removeLast()
                        }
                    }
                    event = parser.next()
                }
                out.joinToString("\n\n").trim().ifEmpty { null }
            }.getOrNull()
        }
    }

    suspend fun recoverOrRescue(
        doi: String?,
        originalUrl: String,
        originalTitle: String,
        existingChars: Int,
        politeEmail: String,
        coreApiKey: String,
        blockedReason: String?,
        fetchCandidate: suspend (OaLocation) -> Pair<String, String>?
    ): OaRecoveredContent? = withContext(Dispatchers.IO) {
        if (doi.isNullOrBlank() || doi.lowercase().startsWith("arxiv:")) return@withContext null

        val candidates = resolveCandidates(
            doi = doi,
            politeEmail = politeEmail,
            coreApiKey = coreApiKey
        )
        if (candidates.isEmpty()) return@withContext null

        val beatChars = if (blockedReason != null) 0 else existingChars
        var attempts = 0

        for (loc in candidates) {
            if (attempts >= MAX_ATTEMPTS) break
            if (!ContentExtractor.isSafePublicHttpUrl(loc.url)) continue
            attempts++

            val extracted = runCatching {
                when (loc.kind) {
                    "jats" -> fetchJats(loc.url, originalTitle)
                    "coretext" -> fetchCoreText(loc.url, coreApiKey, originalTitle)
                    else -> fetchCandidate(loc)
                }
            }.getOrNull() ?: continue

            val (candTitle, candText) = extracted
            if (candText.length <= beatChars || candText.length < MIN_FULL_TEXT_CHARS) {
                continue
            }

            val notice = recoveryNotice(
                loc = loc,
                originalUrl = originalUrl,
                originalChars = existingChars,
                blockedReason = blockedReason
            )
            val recoveryKind = if (blockedReason != null) "rescued" else "substituted"
            return@withContext OaRecoveredContent(
                title = candTitle.ifBlank { originalTitle },
                bodyMarkdown = "$notice\n$candText",
                location = loc,
                recoveryKind = recoveryKind,
                noticeBanner = notice
            )
        }
        null
    }

    private fun resolveCandidates(
        doi: String,
        politeEmail: String,
        coreApiKey: String
    ): List<OaLocation> {
        val out = mutableListOf<OaLocation>()
        if (politeEmail.isNotBlank()) {
            out += resolveUnpaywall(doi, politeEmail)
        }
        resolveEuropePmc(doi)?.let { out += it }
        if (coreApiKey.isNotBlank()) {
            out += resolveCore(doi, coreApiKey)
        }
        return out
    }

    private fun resolveUnpaywall(doi: String, email: String): List<OaLocation> = runCatching {
        val encDoi = URLEncoder.encode(doi, StandardCharsets.UTF_8.name())
        val encEmail = URLEncoder.encode(email, StandardCharsets.UTF_8.name())
        val req = Request.Builder()
            .url("$UNPAYWALL_BASE/$encDoi?email=$encEmail")
            .header("User-Agent", "HyperresearchAndroid/0.13.3")
            .build()

        safeClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            if (root["is_oa"]?.jsonPrimitive?.booleanOrNull != true) return emptyList()

            val rawLocs = mutableListOf<kotlinx.serialization.json.JsonObject>()
            root["best_oa_location"]?.jsonObject?.let { rawLocs += it }
            root["oa_locations"]?.jsonArray?.forEach { el ->
                val obj = el.jsonObject
                if (obj !in rawLocs) rawLocs += obj
            }

            val sorted = rawLocs.sortedWith(
                compareBy<kotlinx.serialization.json.JsonObject>(
                    { if (it["url_for_pdf"]?.jsonPrimitive?.contentOrNull.isNullOrBlank()) 1 else 0 },
                    { VERSION_RANK[it["version"]?.jsonPrimitive?.contentOrNull.orEmpty()] ?: 3 }
                )
            )

            val seen = HashSet<String>()
            val result = mutableListOf<OaLocation>()
            for (wantPdf in listOf(true, false)) {
                for (loc in sorted) {
                    val target = if (wantPdf) {
                        loc["url_for_pdf"]?.jsonPrimitive?.contentOrNull
                    } else {
                        loc["url"]?.jsonPrimitive?.contentOrNull
                    }
                    if (target.isNullOrBlank() || !seen.add(target)) continue
                    result += OaLocation(
                        url = target,
                        resolver = "unpaywall",
                        kind = if (wantPdf) "pdf" else "page",
                        version = loc["version"]?.jsonPrimitive?.contentOrNull,
                        license = loc["license"]?.jsonPrimitive?.contentOrNull,
                        hostType = loc["host_type"]?.jsonPrimitive?.contentOrNull
                    )
                }
            }
            result
        }
    }.getOrDefault(emptyList())

    private fun resolveEuropePmc(doi: String): OaLocation? = runCatching {
        val url = "$EPMC_BASE/search".toHttpUrl().newBuilder()
            .addQueryParameter("query", "DOI:\"$doi\"")
            .addQueryParameter("format", "json")
            .addQueryParameter("resultType", "core")
            .addQueryParameter("pageSize", "1")
            .build()

        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "HyperresearchAndroid/0.13.3")
            .build()

        safeClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val results = root["resultList"]?.jsonObject?.get("result")?.jsonArray ?: return null
            val rec = results.firstOrNull()?.jsonObject ?: return null
            if (rec["isOpenAccess"]?.jsonPrimitive?.contentOrNull != "Y") return null
            val pmcid = rec["pmcid"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
            val encPmcid = URLEncoder.encode(pmcid, StandardCharsets.UTF_8.name())
            OaLocation(
                url = "$EPMC_BASE/$encPmcid/fullTextXML",
                resolver = "europepmc",
                kind = "jats",
                version = "publishedVersion",
                license = rec["license"]?.jsonPrimitive?.contentOrNull,
                hostType = "repository"
            )
        }
    }.getOrNull()

    private fun resolveCore(doi: String, apiKey: String): List<OaLocation> = runCatching {
        val url = CORE_SEARCH_BASE.toHttpUrl().newBuilder()
            .addQueryParameter("q", "doi:\"$doi\"")
            .addQueryParameter("limit", "1")
            .build()
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $apiKey")
            .header("User-Agent", "HyperresearchAndroid/0.13.3")
            .build()

        safeClient.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return emptyList()
            val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
            val rec = root["results"]?.jsonArray?.firstOrNull()?.jsonObject ?: return emptyList()

            val docType = rec["documentType"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val fieldOfStudy = rec["fieldOfStudy"]?.jsonPrimitive?.contentOrNull.orEmpty()
            val version = if (docType.contains("preprint", ignoreCase = true) ||
                fieldOfStudy.contains("preprint", ignoreCase = true)
            ) "submittedVersion" else null
            val license = rec["license"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

            val seen = HashSet<String>()
            val out = mutableListOf<OaLocation>()

            val coreId = rec["id"]?.jsonPrimitive?.contentOrNull?.trim()
            if (!coreId.isNullOrBlank()) {
                val workUrl = "$CORE_WORK_BASE/$coreId"
                seen += workUrl
                out += OaLocation(
                    url = workUrl,
                    resolver = "core",
                    kind = "coretext",
                    version = version,
                    license = license,
                    hostType = "repository"
                )
            }
            val download = rec["downloadUrl"]?.jsonPrimitive?.contentOrNull?.trim()
            if (!download.isNullOrBlank() && seen.add(download)) {
                out += OaLocation(
                    url = download,
                    resolver = "core",
                    kind = "pdf",
                    version = version,
                    license = license,
                    hostType = "repository"
                )
            }
            rec["sourceFulltextUrls"]?.jsonArray?.forEach { el ->
                val target = el.jsonPrimitive.contentOrNull?.trim()
                if (!target.isNullOrBlank() && seen.add(target)) {
                    val isPdf = target.lowercase().contains(".pdf")
                    out += OaLocation(
                        url = target,
                        resolver = "core",
                        kind = if (isPdf) "pdf" else "page",
                        version = version,
                        license = license,
                        hostType = "repository"
                    )
                }
            }
            out
        }
    }.getOrDefault(emptyList())

    private fun fetchJats(url: String, fallbackTitle: String): Pair<String, String>? = runCatching {
        val resp = ContentExtractor.executeSafeHttpGet(safeClient, url) ?: return null
        resp.use {
            if (!it.isSuccessful) return null
            val xml = it.body?.string().orEmpty()
            val md = jatsToMarkdown(xml) ?: return null
            val firstLine = md.lineSequence().firstOrNull().orEmpty()
            val title = if (firstLine.startsWith("# ")) {
                firstLine.removePrefix("# ").trim().ifBlank { fallbackTitle }
            } else fallbackTitle
            title to md
        }
    }.getOrNull()

    private fun fetchCoreText(url: String, apiKey: String, fallbackTitle: String): Pair<String, String>? = runCatching {
        val resp = ContentExtractor.executeSafeHttpGet(
            safeClient,
            url,
            extraHeaders = mapOf("Authorization" to "Bearer $apiKey")
        ) ?: return null
        resp.use {
            if (!it.isSuccessful) return null
            val root = json.parseToJsonElement(it.body?.string().orEmpty()).jsonObject
            val text = root["fullText"]?.jsonPrimitive?.contentOrNull?.trim() ?: return null
            val title = root["title"]?.jsonPrimitive?.contentOrNull?.trim()?.ifBlank { fallbackTitle } ?: fallbackTitle
            title to text
        }
    }.getOrNull()
}
