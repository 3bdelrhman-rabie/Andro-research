package com.hyperresearch.android.network

import com.hyperresearch.android.data.settings.AppSettings
import com.hyperresearch.android.data.settings.LlmProvider
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.util.concurrent.TimeUnit

/**
 * Multi-provider LLM client supporting Gemini, OpenAI, Anthropic, and OpenRouter endpoints.
 * Any <untrusted-source> payloads passed into user prompts remain strictly marked as data.
 */
class LlmClient(
    private val httpClient: OkHttpClient,
    private val json: Json = Json { ignoreUnknownKeys = true }
) {
    private val llmHttpClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(180, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun complete(
        settings: AppSettings,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double = 0.2
    ): Result<String> = withContext(Dispatchers.IO) {
        if (settings.llmApiKey.isBlank()) {
            return@withContext Result.failure(IllegalStateException("Missing LLM API key in Settings"))
        }

        try {
            val text = when (settings.llmProvider) {
                LlmProvider.GEMINI -> callGemini(settings, systemPrompt, userPrompt, temperature)
                LlmProvider.OPENAI, LlmProvider.OPENROUTER -> callOpenAiCompatible(settings, systemPrompt, userPrompt, temperature)
                LlmProvider.ANTHROPIC -> callAnthropic(settings, systemPrompt, userPrompt, temperature)
            }
            Result.success(text)
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Result.failure(t)
        }
    }

    private fun callGemini(
        settings: AppSettings,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double
    ): String {
        val base = settings.llmCustomEndpoint.trimEnd('/')
        val url = "$base/models/${settings.llmModel}:generateContent?key=${settings.llmApiKey}"
        val payload = buildJsonObject {
            put("systemInstruction", buildJsonObject {
                put("parts", buildJsonArray {
                    add(buildJsonObject { put("text", systemPrompt) })
                })
            })
            put("contents", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("parts", buildJsonArray {
                        add(buildJsonObject { put("text", userPrompt) })
                    })
                })
            })
            put("generationConfig", buildJsonObject {
                put("temperature", temperature)
            })
        }.toString()

        val req = Request.Builder()
            .url(url)
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        llmHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Gemini HTTP ${resp.code}: $raw")
            val root = json.parseToJsonElement(raw).jsonObject
            return root["candidates"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                ?: error("Empty Gemini response")
        }
    }

    private fun callOpenAiCompatible(
        settings: AppSettings,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double
    ): String {
        val payload = buildJsonObject {
            put("model", settings.llmModel)
            put("temperature", temperature)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "system")
                    put("content", systemPrompt)
                })
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }.toString()

        val req = Request.Builder()
            .url(settings.llmCustomEndpoint)
            .header("Authorization", "Bearer ${settings.llmApiKey}")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        llmHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("LLM HTTP ${resp.code}: $raw")
            val root = json.parseToJsonElement(raw).jsonObject
            return root["choices"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("message")?.jsonObject?.get("content")?.jsonPrimitive?.contentOrNull
                ?: error("Empty OpenAI-compatible response")
        }
    }

    private fun callAnthropic(
        settings: AppSettings,
        systemPrompt: String,
        userPrompt: String,
        temperature: Double
    ): String {
        val payload = buildJsonObject {
            put("model", settings.llmModel)
            put("max_tokens", 4096)
            put("temperature", temperature)
            put("system", systemPrompt)
            put("messages", buildJsonArray {
                add(buildJsonObject {
                    put("role", "user")
                    put("content", userPrompt)
                })
            })
        }.toString()

        val req = Request.Builder()
            .url(settings.llmCustomEndpoint)
            .header("x-api-key", settings.llmApiKey)
            .header("anthropic-version", "2023-06-01")
            .post(payload.toRequestBody("application/json".toMediaType()))
            .build()

        llmHttpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) error("Anthropic HTTP ${resp.code}: $raw")
            val root = json.parseToJsonElement(raw).jsonObject
            return root["content"]?.jsonArray?.firstOrNull()
                ?.jsonObject?.get("text")?.jsonPrimitive?.contentOrNull
                ?: error("Empty Anthropic response")
        }
    }
}
