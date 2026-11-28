package com.hyperresearch.android.data.settings

import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

enum class LlmProvider(val displayName: String, val defaultEndpoint: String, val defaultModel: String) {
    GEMINI("Google Gemini", "https://generativelanguage.googleapis.com/v1beta", "gemini-2.5-flash"),
    OPENAI("OpenAI", "https://api.openai.com/v1/chat/completions", "gpt-4.1-mini"),
    ANTHROPIC("Anthropic", "https://api.anthropic.com/v1/messages", "claude-sonnet-4-20250514"),
    OPENROUTER("OpenRouter", "https://openrouter.ai/api/v1/chat/completions", "google/gemini-2.5-flash")
}

data class AppSettings(
    val llmProvider: LlmProvider = LlmProvider.GEMINI,
    val llmApiKey: String = "",
    val llmModel: String = LlmProvider.GEMINI.defaultModel,
    val llmCustomEndpoint: String = LlmProvider.GEMINI.defaultEndpoint,
    val tavilyApiKey: String = "",
    val braveApiKey: String = "",
    val serperApiKey: String = "",
    val enableOpenAlex: Boolean = true,
    val enableCrossref: Boolean = true,
    val enablePubMed: Boolean = true,
    val enableArxiv: Boolean = true,
    val academicPoliteEmail: String = "",
    val mcpPort: Int = 8080,
    val coreApiKey: String = "",
    val semanticScholarApiKey: String = ""
)

class SettingsRepository(context: Context) {
    private val prefs: SharedPreferences = createEncryptedPrefs(context)
    private val _settings = MutableStateFlow(load())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun createEncryptedPrefs(context: Context): SharedPreferences {
        return try {
            val masterKey = MasterKey.Builder(context)
                .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
                .build()
            EncryptedSharedPreferences.create(
                context,
                "hyperresearch_secure_settings",
                masterKey,
                EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
                EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
            )
        } catch (_: Exception) {
            context.getSharedPreferences("hyperresearch_settings_fallback", Context.MODE_PRIVATE)
        }
    }

    private fun load(): AppSettings {
        val providerName = prefs.getString("llm_provider", LlmProvider.GEMINI.name) ?: LlmProvider.GEMINI.name
        val provider = LlmProvider.entries.firstOrNull { it.name == providerName } ?: LlmProvider.GEMINI
        return AppSettings(
            llmProvider = provider,
            llmApiKey = prefs.getString("llm_api_key", "") ?: "",
            llmModel = prefs.getString("llm_model", provider.defaultModel) ?: provider.defaultModel,
            llmCustomEndpoint = prefs.getString("llm_endpoint", provider.defaultEndpoint) ?: provider.defaultEndpoint,
            tavilyApiKey = prefs.getString("tavily_api_key", "") ?: "",
            braveApiKey = prefs.getString("brave_api_key", "") ?: "",
            serperApiKey = prefs.getString("serper_api_key", "") ?: "",
            enableOpenAlex = prefs.getBoolean("enable_openalex", true),
            enableCrossref = prefs.getBoolean("enable_crossref", true),
            enablePubMed = prefs.getBoolean("enable_pubmed", true),
            enableArxiv = prefs.getBoolean("enable_arxiv", true),
            academicPoliteEmail = prefs.getString("academic_email", "") ?: "",
            mcpPort = prefs.getInt("mcp_port", 8080).coerceIn(1024, 65535),
            coreApiKey = prefs.getString("core_api_key", "") ?: "",
            semanticScholarApiKey = prefs.getString("s2_api_key", "") ?: ""
        )
    }

    fun update(transform: (AppSettings) -> AppSettings) {
        val updated = transform(_settings.value)
        prefs.edit()
            .putString("llm_provider", updated.llmProvider.name)
            .putString("llm_api_key", updated.llmApiKey)
            .putString("llm_model", updated.llmModel)
            .putString("llm_endpoint", updated.llmCustomEndpoint)
            .putString("tavily_api_key", updated.tavilyApiKey)
            .putString("brave_api_key", updated.braveApiKey)
            .putString("serper_api_key", updated.serperApiKey)
            .putBoolean("enable_openalex", updated.enableOpenAlex)
            .putBoolean("enable_crossref", updated.enableCrossref)
            .putBoolean("enable_pubmed", updated.enablePubMed)
            .putBoolean("enable_arxiv", updated.enableArxiv)
            .putString("academic_email", updated.academicPoliteEmail)
            .putInt("mcp_port", updated.mcpPort.coerceIn(1024, 65535))
            .putString("core_api_key", updated.coreApiKey)
            .putString("s2_api_key", updated.semanticScholarApiKey)
            .apply()
        _settings.value = updated
    }
}
