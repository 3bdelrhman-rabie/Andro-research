package com.hyperresearch.android.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hyperresearch.android.HyperresearchApplication
import com.hyperresearch.android.data.local.ContradictionEntity
import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.FinalReportEntity
import com.hyperresearch.android.data.local.InvestigationEntity
import com.hyperresearch.android.data.local.McpConnectionLogEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.data.local.StepProgressEntity
import com.hyperresearch.android.data.repository.VaultMarkdownExporter
import com.hyperresearch.android.data.settings.AppSettings
import com.hyperresearch.android.data.settings.LlmProvider
import com.hyperresearch.android.engine.Modality
import com.hyperresearch.android.engine.PipelineTier
import com.hyperresearch.android.mcp.McpForegroundService
import com.hyperresearch.android.mcp.McpServerStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class HyperresearchViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as HyperresearchApplication
    private val vaultRepo = app.vaultRepository
    private val settingsRepo = app.settingsRepository

    val settings: StateFlow<AppSettings> = settingsRepo.settings
    val mcpStatus: StateFlow<McpServerStatus> = app.mcpServer.status
    val mcpLogs: StateFlow<List<McpConnectionLogEntity>> = vaultRepo.observeMcpLogs()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val investigations: StateFlow<List<InvestigationEntity>> = vaultRepo.observeInvestigations()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selectedInvestigationId = MutableStateFlow<String?>(null)
    val selectedInvestigationId: StateFlow<String?> = _selectedInvestigationId.asStateFlow()

    val selectedSteps: StateFlow<List<StepProgressEntity>> = _selectedInvestigationId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else vaultRepo.observeStepProgress(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedSources: StateFlow<List<SourceEntity>> = _selectedInvestigationId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else vaultRepo.observeSources(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedQuotes: StateFlow<List<ExtractedQuoteEntity>> = _selectedInvestigationId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else vaultRepo.observeQuotes(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedContradictions: StateFlow<List<ContradictionEntity>> = _selectedInvestigationId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else vaultRepo.observeContradictions(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedReport: StateFlow<FinalReportEntity?> = _selectedInvestigationId
        .flatMapLatest { id -> if (id == null) flowOf(null) else vaultRepo.observeReport(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    fun selectInvestigation(id: String) {
        _selectedInvestigationId.value = id
    }

    fun startResearch(query: String, tier: PipelineTier, modality: Modality) {
        if (query.isBlank()) return
        viewModelScope.launch(Dispatchers.IO) {
            app.pipelineEngine.runInvestigation(query.trim(), tier, modality, settingsRepo.settings.value)
                .catch { e -> _statusBanner.value = "Pipeline error: ${e.message}" }
                .collect { event ->
                    if (_selectedInvestigationId.value == null || _selectedInvestigationId.value != event.investigationId) {
                        _selectedInvestigationId.value = event.investigationId
                    }
                    _statusBanner.value = "Step ${event.step.stepCode}: ${event.message}"
                }
        }
    }

    fun toggleMcpServer(enable: Boolean, port: Int) {
        settingsRepo.update { it.copy(mcpPort = port.coerceIn(1024, 65535)) }
        if (enable) {
            McpForegroundService.start(app, port.coerceIn(1024, 65535))
        } else {
            McpForegroundService.stop(app)
        }
    }

    fun copyMcpSseConfig() {
        val clipboard = app.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        val config = mcpStatus.value.clientConfigJson
        clipboard.setPrimaryClip(ClipData.newPlainText("Hyperresearch MCP SSE Config", config))
        _statusBanner.value = "Copied SSE config (${mcpStatus.value.sseEndpointUrl})"
    }

    fun clearMcpLogs() {
        viewModelScope.launch(Dispatchers.IO) {
            vaultRepo.clearMcpLogs()
        }
    }

    fun exportSelectedMarkdown() {
        val invId = _selectedInvestigationId.value ?: investigations.value.firstOrNull()?.id ?: return
        viewModelScope.launch(Dispatchers.IO) {
            val inv = vaultRepo.getInvestigation(invId) ?: return@launch
            val report = vaultRepo.getReport(invId)
            val sources = vaultRepo.getSources(invId)
            val quotes = vaultRepo.getQuotes(invId)
            val contradictions = vaultRepo.getContradictions(invId)

            val md = VaultMarkdownExporter.buildMarkdownBundle(inv, report, sources, quotes, contradictions)
            val file = VaultMarkdownExporter.writeToVaultExportDir(app, inv, md)
            _statusBanner.value = "Exported ${file.name}"
        }
    }

    fun updateSettings(update: (AppSettings) -> AppSettings) {
        settingsRepo.update(update)
    }

    fun saveSettings(updated: AppSettings) {
        settingsRepo.update { updated }
        _statusBanner.value = "Settings saved"
    }

    fun selectProvider(provider: LlmProvider) {
        settingsRepo.update {
            it.copy(
                llmProvider = provider,
                llmModel = provider.defaultModel,
                llmCustomEndpoint = provider.defaultEndpoint
            )
        }
    }

    fun dismissBanner() {
        _statusBanner.value = null
    }
}

