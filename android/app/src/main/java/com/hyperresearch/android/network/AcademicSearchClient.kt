package com.hyperresearch.android.network

import com.hyperresearch.android.data.settings.AppSettings
import com.hyperresearch.android.engine.CandidateWork
import com.hyperresearch.android.engine.SourceTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

data class DoiEnrichment(
    val doi: String,
    val citationCount: Int? = null,
    val isRetracted: Boolean = false,
    val venue: String? = null,
    val year: Int? = null,
    val oaUrl: String? = null
)

/**
 * Multi-provider scholarly search & DOI enrichment client mirroring `hyperresearch/core/scholar.py`:
 * - OpenAlex (/works, reconstructing abstract_inverted_index + DOI enrichment)
 * - Crossref (/works, stripping JATS XML markup)
 * - PubMed E-utilities (esearch + efetch XML with full AbstractText & Retracted Publication flagging)
 * - ArXiv Atom API (export.arxiv.org/api/query with HTTPS normalization)
 * - Semantic Scholar DOI / arXiv: fallback (x-api-key scoped strictly to `api.semanticscholar.org`)
 * - Per-host courtesy throttle + HTTP 429 Retry-After backoff (capped at 60s, max 3 attempts)
 */
class AcademicSearchClient(
    private val httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val hostLastCallMs = ConcurrentHashMap<String, Long>()
    private val hostMutexes = ConcurrentHashMap<String, Mutex>()

    companion object {
        private val HOST_DELAY_MS = mapOf(
            "api.openalex.org" to 110L,
            "api.crossref.org" to 120L,
            "eutils.ncbi.nlm.nih.gov" to 350L,
            "export.arxiv.org" to 500L,
            "api.semanticscholar.org" to 1050L
        )
        private const val MAX_RETRY_AFTER_S = 60L
        private const val MAX_ATTEMPTS = 3

        fun isSemanticScholarHost(host: String): Boolean =
            host.equals("api.semanticscholar.org", ignoreCase = true)
    }

    private suspend fun executeWithThrottleAndRetry(request: Request): Response? {
        val host = request.url.host.lowercase()
        val minGap = HOST_DELAY_MS[host] ?: 100L
        val mutex = hostMutexes.getOrPut(host) { Mutex() }

        for (attempt in 1..MAX_ATTEMPTS) {
            mutex.withLock {
                val now = System.currentTimeMillis()
                val last = hostLastCallMs[host] ?: 0L
                val wait = (last + minGap) - now
                if (wait > 0) delay(wait)
                hostLastCallMs[host] = System.currentTimeMillis()
            }

            val resp = runCatching { httpClient.newCall(request).execute() }.getOrNull() ?: return null
            if (resp.code == 429 && attempt < MAX_ATTEMPTS) {
                val retryAfterS = resp.header("Retry-After")?.toLongOrNull()?.coerceIn(1L, MAX_RETRY_AFTER_S)
                    ?: (2L * attempt)
                resp.close()
                delay(retryAfterS * 1000L)
                continue
            }
            if (resp.code in 500..599 && attempt < MAX_ATTEMPTS) {
                resp.close()
                delay(1000L * attempt)
                continue
            }
            return resp
        }
        return null
    }

    suspend fun searchAll(query: String, settings: AppSettings, perProvider: Int = 6): List<CandidateWork> =
        coroutineScope {
            val jobs = buildList {
                if (settings.enableOpenAlex) {
                    add(async { runCatching { searchOpenAlex(query, settings.academicPoliteEmail, perProvider) }.getOrDefault(emptyList()) })
                }
                if (settings.enableCrossref) {
                    add(async { runCatching { searchCrossref(query, settings.academicPoliteEmail, perProvider) }.getOrDefault(emptyList()) })
                }
                if (settings.enablePubMed) {
                    add(async { runCatching { searchPubMed(query, perProvider) }.getOrDefault(emptyList()) })
                }
                if (settings.enableArxiv) {
                    add(async { runCatching { searchArxiv(query, perProvider) }.getOrDefault(emptyList()) })
                }
            }
            jobs.awaitAll().flatten()
        }

    /**
     * Exact port of `core/scholar.py` DOI enrichment cascade:
     * 1. OpenAlex DOI endpoint (`/works/https://doi.org/{doi}`) when non-arXiv DOI
     * 2. Semantic Scholar fallback (`/graph/v1/paper/{DOI_or_ARXIV:id}`), scoping API key to `api.semanticscholar.org`
     */
    suspend fun enrichWorkByDoi(doi: String, settings: AppSettings): DoiEnrichment? = withContext(Dispatchers.IO) {
        val cleanDoi = doi.trim().removePrefix("https://doi.org/")
        if (cleanDoi.isBlank()) return@withContext null

        if (!cleanDoi.startsWith("arXiv:", ignoreCase = true)) {
            val enc = URLEncoder.encode("https://doi.org/$cleanDoi", StandardCharsets.UTF_8.name())
            val urlBuilder = "https://api.openalex.org/works/$enc".toHttpUrl().newBuilder()
            if (settings.academicPoliteEmail.isNotBlank()) {
                urlBuilder.addQueryParameter("mailto", settings.academicPoliteEmail)
            }
            val req = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", "HyperresearchAndroid/0.13.3")
                .build()
            executeWithThrottleAndRetry(req)?.use { resp ->
                if (resp.isSuccessful) {
                    val obj = runCatching { json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject }.getOrNull()
                    if (obj != null) {
                        return@withContext DoiEnrichment(
                            doi = cleanDoi,
                            citationCount = obj["cited_by_count"]?.jsonPrimitive?.intOrNull,
                            isRetracted = obj["is_retracted"]?.jsonPrimitive?.booleanOrNull ?: false,
                            venue = obj["primary_location"]?.jsonObject?.get("source")?.jsonObject?.get("display_name")?.jsonPrimitive?.contentOrNull,
                            year = obj["publication_year"]?.jsonPrimitive?.intOrNull,
                            oaUrl = obj["open_access"]?.jsonObject?.get("oa_url")?.jsonPrimitive?.contentOrNull
                        )
                    }
                }
            }
        }

        // Semantic Scholar fallback (supports both DOI and ARXIV:id)
        val s2Id = if (cleanDoi.startsWith("arXiv:", ignoreCase = true)) {
            "ARXIV:${cleanDoi.substringAfter(':')}"
        } else {
            cleanDoi
        }
        val s2Url = "https://api.semanticscholar.org/graph/v1/paper/${URLEncoder.encode(s2Id, StandardCharsets.UTF_8.name())}".toHttpUrl()
            .newBuilder()
            .addQueryParameter("fields", "citationCount,venue,year,openAccessPdf,publicationTypes")
            .build()
        val reqBuilder = Request.Builder()
            .url(s2Url)
            .header("User-Agent", "HyperresearchAndroid/0.13.3")
        if (settings.semanticScholarApiKey.isNotBlank() && isSemanticScholarHost(s2Url.host)) {
            reqBuilder.header("x-api-key", settings.semanticScholarApiKey)
        }
        executeWithThrottleAndRetry(reqBuilder.build())?.use { resp ->
            if (resp.isSuccessful) {
                val obj = runCatching { json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject }.getOrNull()
                if (obj != null) {
                    val pubTypes = obj["publicationTypes"]?.jsonArray
                        ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                        .orEmpty()
                    val retracted = pubTypes.any { it.contains("Retracted", ignoreCase = true) }
                    return@withContext DoiEnrichment(
                        doi = cleanDoi,
                        citationCount = obj["citationCount"]?.jsonPrimitive?.intOrNull,
                        isRetracted = retracted,
                        venue = obj["venue"]?.jsonPrimitive?.contentOrNull,
                        year = obj["year"]?.jsonPrimitive?.intOrNull,
                        oaUrl = obj["openAccessPdf"]?.jsonObject?.get("url")?.jsonPrimitive?.contentOrNull
                    )
                }
            }
        }
        null
    }

    suspend fun searchOpenAlex(query: String, politeEmail: String, limit: Int): List<CandidateWork> =
        withContext(Dispatchers.IO) {
            val urlBuilder = "https://api.openalex.org/works".toHttpUrl().newBuilder()
                .addQueryParameter("search", query)
                .addQueryParameter("per-page", limit.coerceIn(1, 25).toString())
            if (politeEmail.isNotBlank()) {
                urlBuilder.addQueryParameter("mailto", politeEmail)
            }
            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", "HyperresearchAndroid/0.13.3")
                .build()

            executeWithThrottleAndRetry(request)?.use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val body = resp.body?.string().orEmpty()
                val root = json.parseToJsonElement(body).jsonObject
                val results = root["results"]?.jsonArray ?: return@withContext emptyList()

                results.mapNotNull { el ->
                    val obj = el.jsonObject
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val doi = obj["doi"]?.jsonPrimitive?.contentOrNull?.removePrefix("https://doi.org/")
                    val id = obj["id"]?.jsonPrimitive?.contentOrNull ?: UUID.randomUUID().toString()
                    val oaUrl = obj["open_access"]?.jsonObject?.get("oa_url")?.jsonPrimitive?.contentOrNull
                    val landingUrl = obj["primary_location"]?.jsonObject?.get("landing_page_url")?.jsonPrimitive?.contentOrNull
                    val abstractText = reconstructInvertedAbstract(obj["abstract_inverted_index"]?.jsonObject)
                    val citedBy = obj["cited_by_count"]?.jsonPrimitive?.intOrNull
                    val year = obj["publication_year"]?.jsonPrimitive?.intOrNull
                    val isRetracted = obj["is_retracted"]?.jsonPrimitive?.booleanOrNull ?: false
                    val venue = obj["primary_location"]?.jsonObject?.get("source")?.jsonObject?.get("display_name")?.jsonPrimitive?.contentOrNull.orEmpty()
                    val authors = obj["authorships"]?.jsonArray
                        ?.take(4)
                        ?.mapNotNull { it.jsonObject["author"]?.jsonObject?.get("display_name")?.jsonPrimitive?.contentOrNull }
                        ?.joinToString(", ")
                        .orEmpty()

                    CandidateWork(
                        id = "oa-${id.substringAfterLast('/')}",
                        title = title,
                        url = oaUrl ?: landingUrl ?: (doi?.let { "https://doi.org/$it" } ?: id),
                        doi = doi,
                        year = year,
                        authors = authors,
                        venue = venue,
                        abstractText = abstractText,
                        citationCount = citedBy,
                        provider = "openalex",
                        sourceTier = SourceTier.INSTITUTIONAL,
                        isRetracted = isRetracted,
                        oaUrl = oaUrl
                    )
                }
            } ?: emptyList()
        }

    suspend fun searchCrossref(query: String, politeEmail: String, limit: Int): List<CandidateWork> =
        withContext(Dispatchers.IO) {
            val urlBuilder = "https://api.crossref.org/works".toHttpUrl().newBuilder()
                .addQueryParameter("query", query)
                .addQueryParameter("rows", limit.coerceIn(1, 20).toString())
            if (politeEmail.isNotBlank()) {
                urlBuilder.addQueryParameter("mailto", politeEmail)
            }
            val request = Request.Builder()
                .url(urlBuilder.build())
                .header("User-Agent", "HyperresearchAndroid/0.13.3")
                .build()

            executeWithThrottleAndRetry(request)?.use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val items = root["message"]?.jsonObject?.get("items")?.jsonArray ?: return@withContext emptyList()

                items.mapNotNull { el ->
                    val obj = el.jsonObject
                    val title = obj["title"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull ?: return@mapNotNull null
                    val doi = obj["DOI"]?.jsonPrimitive?.contentOrNull
                    val rawAbstract = obj["abstract"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val cleanAbstract = rawAbstract.replace(Regex("""<[^>]+>"""), " ").replace(Regex("""\s+"""), " ").trim()
                    val year = obj["published"]?.jsonObject?.get("date-parts")?.jsonArray
                        ?.firstOrNull()?.jsonArray?.firstOrNull()?.jsonPrimitive?.intOrNull
                    val citedBy = obj["is-referenced-by-count"]?.jsonPrimitive?.intOrNull
                    val venue = obj["container-title"]?.jsonArray?.firstOrNull()?.jsonPrimitive?.contentOrNull.orEmpty()
                    val authors = obj["author"]?.jsonArray?.take(4)?.mapNotNull { authorEl ->
                        val a = authorEl.jsonObject
                        listOfNotNull(
                            a["given"]?.jsonPrimitive?.contentOrNull,
                            a["family"]?.jsonPrimitive?.contentOrNull
                        ).joinToString(" ").ifBlank { null }
                    }?.joinToString(", ").orEmpty()

                    CandidateWork(
                        id = "cr-${(doi ?: title.hashCode().toString()).replace("/", "_")}",
                        title = title,
                        url = doi?.let { "https://doi.org/$it" } ?: obj["URL"]?.jsonPrimitive?.contentOrNull.orEmpty(),
                        doi = doi,
                        year = year,
                        authors = authors,
                        venue = venue,
                        abstractText = cleanAbstract,
                        citationCount = citedBy,
                        provider = "crossref",
                        sourceTier = SourceTier.INSTITUTIONAL
                    )
                }
            } ?: emptyList()
        }

    suspend fun searchPubMed(query: String, limit: Int): List<CandidateWork> =
        withContext(Dispatchers.IO) {
            val esearchUrl = "https://eutils.ncbi.nlm.nih.gov/entrez/eutils/esearch.fcgi".toHttpUrl().newBuilder()
                .addQueryParameter("db", "pubmed")
                .addQueryParameter("retmode", "json")
                .addQueryParameter("retmax", limit.coerceIn(1, 15).toString())
                .addQueryParameter("term", query)
                .build()

            val ids = executeWithThrottleAndRetry(
                Request.Builder().url(esearchUrl).header("User-Agent", "HyperresearchAndroid/0.13.3").build()
            )?.use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                root["esearchresult"]?.jsonObject?.get("idlist")?.jsonArray
                    ?.mapNotNull { it.jsonPrimitive.contentOrNull }
                    .orEmpty()
            }.orEmpty()
            if (ids.isEmpty()) return@withContext emptyList()

            val efetchUrl = "https://eutils.ncbi.nlm.nih.gov/entrez/eutils/efetch.fcgi".toHttpUrl().newBuilder()
                .addQueryParameter("db", "pubmed")
                .addQueryParameter("retmode", "xml")
                .addQueryParameter("id", ids.joinToString(","))
                .build()

            executeWithThrottleAndRetry(
                Request.Builder().url(efetchUrl).header("User-Agent", "HyperresearchAndroid/0.13.3").build()
            )?.use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                parsePubMedEfetchXml(resp.body?.string().orEmpty())
            } ?: emptyList()
        }

    private fun parsePubMedEfetchXml(xml: String): List<CandidateWork> {
        if (xml.isBlank()) return emptyList()
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        val works = mutableListOf<CandidateWork>()
        var inArticle = false
        var inPubmedData = false
        var inJournal = false
        var inPubDate = false
        var inAuthor = false

        var pmid = ""
        var title = ""
        val abstractParts = mutableListOf<String>()
        var currentAbstract = StringBuilder()
        var currentAbstractLabel = ""
        var venue = ""
        var yearText = ""
        var doi: String? = null
        var isRetracted = false

        val authors = mutableListOf<String>()
        var lastName = ""
        var foreName = ""

        var currentTag = ""
        var currentIdType = ""
        var currentPubType = ""
        var eventType = parser.eventType

        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name
                    when (currentTag) {
                        "PubmedArticle" -> {
                            inArticle = true
                            inPubmedData = false
                            pmid = ""
                            title = ""
                            abstractParts.clear()
                            venue = ""
                            yearText = ""
                            doi = null
                            isRetracted = false
                            authors.clear()
                        }
                        "PubmedData" -> inPubmedData = true
                        "Journal" -> inJournal = true
                        "PubDate" -> inPubDate = true
                        "Author" -> {
                            inAuthor = true
                            lastName = ""
                            foreName = ""
                        }
                        "AbstractText" -> {
                            currentAbstract = StringBuilder()
                            currentAbstractLabel = parser.getAttributeValue(null, "Label").orEmpty()
                        }
                        "ArticleId" -> {
                            currentIdType = parser.getAttributeValue(null, "IdType").orEmpty()
                        }
                        "PublicationType" -> {
                            currentPubType = ""
                        }
                    }
                }

                XmlPullParser.TEXT -> if (inArticle) {
                    val text = parser.text.orEmpty()
                    when (currentTag) {
                        "PMID" -> if (!inPubmedData && pmid.isBlank()) pmid += text
                        "ArticleTitle" -> title += text
                        "AbstractText" -> currentAbstract.append(text)
                        "Title" -> if (inJournal) venue += text
                        "Year", "MedlineDate" -> if (inPubDate && yearText.isBlank()) yearText += text
                        "LastName" -> if (inAuthor) lastName += text
                        "ForeName" -> if (inAuthor) foreName += text
                        "ArticleId" -> if (currentIdType.equals("doi", ignoreCase = true) && doi == null) {
                            doi = text.trim()
                        }
                        "PublicationType" -> currentPubType += text
                    }
                }

                XmlPullParser.END_TAG -> {
                    when (parser.name) {
                        "AbstractText" -> {
                            val cleanPart = currentAbstract.toString().replace(Regex("""\s+"""), " ").trim()
                            if (cleanPart.isNotBlank()) {
                                val prefixed = if (currentAbstractLabel.isNotBlank()) "$currentAbstractLabel: $cleanPart" else cleanPart
                                abstractParts += prefixed
                            }
                        }
                        "Journal" -> inJournal = false
                        "PubDate" -> inPubDate = false
                        "Author" -> {
                            val full = listOf(foreName.trim(), lastName.trim()).filter { it.isNotBlank() }.joinToString(" ")
                            if (full.isNotBlank()) authors += full
                            inAuthor = false
                        }
                        "PublicationType" -> {
                            if (currentPubType.contains("Retracted Publication", ignoreCase = true)) {
                                isRetracted = true
                            }
                        }
                        "ArticleId" -> currentIdType = ""
                        "PubmedData" -> inPubmedData = false
                        "PubmedArticle" -> {
                            val cleanPmid = pmid.trim()
                            val cleanTitle = title.replace(Regex("""\s+"""), " ").trim().trimEnd('.')
                            if (cleanPmid.isNotBlank() && cleanTitle.isNotBlank()) {
                                val parsedYear = Regex("""\b(19|20)\d{2}\b""").find(yearText)?.value?.toIntOrNull()
                                works += CandidateWork(
                                    id = "pmid-$cleanPmid",
                                    title = cleanTitle,
                                    url = "https://pubmed.ncbi.nlm.nih.gov/$cleanPmid/",
                                    doi = doi?.takeIf { it.isNotBlank() },
                                    year = parsedYear,
                                    authors = authors.take(4).joinToString(", "),
                                    venue = venue.replace(Regex("""\s+"""), " ").trim(),
                                    abstractText = abstractParts.joinToString(" "),
                                    citationCount = null,
                                    provider = "pubmed",
                                    sourceTier = SourceTier.GROUND_TRUTH,
                                    isRetracted = isRetracted
                                )
                            }
                            inArticle = false
                        }
                    }
                    currentTag = ""
                }
            }
            eventType = parser.next()
        }
        return works
    }

    suspend fun searchArxiv(query: String, limit: Int): List<CandidateWork> =
        withContext(Dispatchers.IO) {
            val url = "https://export.arxiv.org/api/query".toHttpUrl().newBuilder()
                .addQueryParameter("search_query", "all:$query")
                .addQueryParameter("start", "0")
                .addQueryParameter("max_results", limit.coerceIn(1, 20).toString())
                .build()

            executeWithThrottleAndRetry(
                Request.Builder().url(url).header("User-Agent", "HyperresearchAndroid/0.13.3").build()
            )?.use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                parseArxivAtom(resp.body?.string().orEmpty())
            } ?: emptyList()
        }

    private fun parseArxivAtom(xml: String): List<CandidateWork> {
        val factory = XmlPullParserFactory.newInstance()
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        val works = mutableListOf<CandidateWork>()
        var inEntry = false
        var currentTag = ""
        var title = ""
        var summary = ""
        var idUrl = ""
        var published = ""
        var entryDoi = ""
        val authors = mutableListOf<String>()

        var eventType = parser.eventType
        while (eventType != XmlPullParser.END_DOCUMENT) {
            when (eventType) {
                XmlPullParser.START_TAG -> {
                    currentTag = parser.name
                    if (currentTag == "entry") {
                        inEntry = true
                        title = ""
                        summary = ""
                        idUrl = ""
                        published = ""
                        entryDoi = ""
                        authors.clear()
                    }
                }
                XmlPullParser.TEXT -> if (inEntry) {
                    val text = parser.text.orEmpty()
                    when (currentTag) {
                        "title" -> title += text
                        "summary" -> summary += text
                        "id" -> idUrl += text
                        "published" -> published += text
                        "doi", "arxiv:doi" -> entryDoi += text
                        "name" -> authors += text.trim()
                    }
                }
                XmlPullParser.END_TAG -> {
                    if (parser.name == "entry" && inEntry) {
                        val normalizedUrl = idUrl.trim().replaceFirst("http://", "https://")
                        val arxivId = normalizedUrl.substringAfterLast('/')
                        val year = published.take(4).toIntOrNull()
                        if (title.isNotBlank() && normalizedUrl.isNotBlank()) {
                            works += CandidateWork(
                                id = "arxiv-$arxivId",
                                title = title.replace(Regex("""\s+"""), " ").trim(),
                                url = normalizedUrl,
                                doi = entryDoi.trim().ifBlank { "arXiv:$arxivId" },
                                year = year,
                                authors = authors.take(4).joinToString(", "),
                                venue = "arXiv",
                                abstractText = summary.replace(Regex("""\s+"""), " ").trim(),
                                citationCount = null,
                                provider = "arxiv",
                                sourceTier = SourceTier.PRACTITIONER,
                                oaUrl = normalizedUrl.replace("/abs/", "/pdf/")
                            )
                        }
                        inEntry = false
                    }
                    currentTag = ""
                }
            }
            eventType = parser.next()
        }
        return works
    }

    private fun reconstructInvertedAbstract(inverted: JsonObject?): String {
        if (inverted == null || inverted.isEmpty()) return ""
        val tokens = mutableListOf<Pair<Int, String>>()
        for ((word, positionsEl) in inverted) {
            for (pos in positionsEl.jsonArray) {
                val idx = pos.jsonPrimitive.intOrNull ?: continue
                tokens += idx to word
            }
        }
        return tokens.sortedBy { it.first }.joinToString(" ") { it.second }
    }
}
