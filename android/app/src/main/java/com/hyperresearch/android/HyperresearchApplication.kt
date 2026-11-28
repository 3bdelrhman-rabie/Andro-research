package com.hyperresearch.android

import android.app.Application
import com.hyperresearch.android.data.local.HyperresearchDatabase
import com.hyperresearch.android.data.repository.VaultRepository
import com.hyperresearch.android.data.settings.SettingsRepository
import com.hyperresearch.android.engine.ResearchPipelineEngine
import com.hyperresearch.android.mcp.McpSseServer
import com.hyperresearch.android.network.AcademicSearchClient
import com.hyperresearch.android.network.ContentExtractor
import com.hyperresearch.android.network.LlmClient
import com.hyperresearch.android.network.WebSearchClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

class HyperresearchApplication : Application() {
    val applicationScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    val database: HyperresearchDatabase by lazy { HyperresearchDatabase.getInstance(this) }
    val vaultRepository: VaultRepository by lazy { VaultRepository(database.dao()) }
    val settingsRepository: SettingsRepository by lazy { SettingsRepository(this) }

    val academicClient: AcademicSearchClient by lazy { AcademicSearchClient(httpClient) }
    val webClient: WebSearchClient by lazy { WebSearchClient(httpClient) }
    val contentExtractor: ContentExtractor by lazy { ContentExtractor(this, httpClient) }
    val llmClient: LlmClient by lazy { LlmClient(httpClient) }

    val pipelineEngine: ResearchPipelineEngine by lazy {
        ResearchPipelineEngine(
            vaultRepository = vaultRepository,
            academicClient = academicClient,
            webClient = webClient,
            contentExtractor = contentExtractor,
            llmClient = llmClient
        )
    }

    val mcpServer: McpSseServer by lazy {
        McpSseServer(
            vaultRepository = vaultRepository,
            pipelineEngine = pipelineEngine,
            settingsRepository = settingsRepository,
            contentExtractor = contentExtractor,
            scope = applicationScope
        )
    }
}

