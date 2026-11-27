package com.hyperresearch.android.network

import com.hyperresearch.android.data.settings.AppSettings
import com.hyperresearch.android.engine.CandidateWork
import com.hyperresearch.android.engine.SourceTier
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody

/**
 * Web Search client supporting Tavily, Brave Search, and Serper APIs configured by the user.
 */
class WebSearchClient(
    private val httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    suspend fun searchWeb(query: String, settings: AppSettings, limit: Int = 6): List<CandidateWork> =
        coroutineScope {
            val jobs = buildList {
                if (settings.tavilyApiKey.isNotBlank()) {
                    add(async { runCatching { searchTavily(query, settings.tavilyApiKey, limit) }.getOrDefault(emptyList()) })
                }
                if (settings.braveApiKey.isNotBlank()) {
                    add(async { runCatching { searchBrave(query, settings.braveApiKey, limit) }.getOrDefault(emptyList()) })
                }
                if (settings.serperApiKey.isNotBlank()) {
                    add(async { runCatching { searchSerper(query, settings.serperApiKey, limit) }.getOrDefault(emptyList()) })
                }
            }
            jobs.awaitAll().flatten()
        }

    private suspend fun searchTavily(query: String, apiKey: String, limit: Int): List<CandidateWork> =
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject {
                put("api_key", apiKey)
                put("query", query)
                put("search_depth", "advanced")
                put("max_results", limit.coerceIn(1, 15))
            }.toString()

            val request = Request.Builder()
                .url("https://api.tavily.com/search")
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val results = root["results"]?.jsonArray ?: return@withContext emptyList()
                results.mapIndexedNotNull { idx, el ->
                    val obj = el.jsonObject
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
                    val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
                    val content = obj["content"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    CandidateWork(
                        id = "tavily-${url.hashCode()}-$idx",
                        title = title,
                        url = url,
                        abstractText = content,
                        provider = "tavily",
                        sourceTier = inferTierFromUrl(url)
                    )
                }
            }
        }

    private suspend fun searchBrave(query: String, apiKey: String, limit: Int): List<CandidateWork> =
        withContext(Dispatchers.IO) {
            val url = "https://api.search.brave.com/res/v1/web/search".toHttpUrl().newBuilder()
                .addQueryParameter("q", query)
                .addQueryParameter("count", limit.coerceIn(1, 20).toString())
                .build()

            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("X-Subscription-Token", apiKey)
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val results = root["web"]?.jsonObject?.get("results")?.jsonArray ?: return@withContext emptyList()
                results.mapIndexedNotNull { idx, el ->
                    val obj = el.jsonObject
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
                    val link = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
                    val desc = obj["description"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    CandidateWork(
                        id = "brave-${link.hashCode()}-$idx",
                        title = title,
                        url = link,
                        abstractText = desc,
                        provider = "brave",
                        sourceTier = inferTierFromUrl(link)
                    )
                }
            }
        }

    private suspend fun searchSerper(query: String, apiKey: String, limit: Int): List<CandidateWork> =
        withContext(Dispatchers.IO) {
            val payload = buildJsonObject {
                put("q", query)
                put("num", limit.coerceIn(1, 20))
            }.toString()

            val request = Request.Builder()
                .url("https://google.serper.dev/search")
                .header("X-API-KEY", apiKey)
                .post(payload.toRequestBody("application/json".toMediaType()))
                .build()

            httpClient.newCall(request).execute().use { resp ->
                if (!resp.isSuccessful) return@withContext emptyList()
                val root = json.parseToJsonElement(resp.body?.string().orEmpty()).jsonObject
                val organic = root["organic"]?.jsonArray ?: return@withContext emptyList()
                organic.mapIndexedNotNull { idx, el ->
                    val obj = el.jsonObject
                    val title = obj["title"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
                    val link = obj["link"]?.jsonPrimitive?.contentOrNull ?: return@mapIndexedNotNull null
                    val snippet = obj["snippet"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    CandidateWork(
                        id = "serper-${link.hashCode()}-$idx",
                        title = title,
                        url = link,
                        abstractText = snippet,
                        provider = "serper",
                        sourceTier = inferTierFromUrl(link)
                    )
                }
            }
        }

    private fun inferTierFromUrl(url: String): SourceTier {
        val lower = url.lowercase()
        return when {
            lower.contains(".gov") || lower.contains(".edu") || lower.contains("nature.com") || lower.contains("science.org") ->
                SourceTier.INSTITUTIONAL
            lower.contains("github.com") || lower.contains("arxiv.org") ->
                SourceTier.PRACTITIONER
            else -> SourceTier.COMMENTARY
        }
    }
}
