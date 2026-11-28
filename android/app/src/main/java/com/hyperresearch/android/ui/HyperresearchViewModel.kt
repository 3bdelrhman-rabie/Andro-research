package com.hyperresearch.android.ui

import android.app.Application
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.hyperresearch.android.HyperresearchApplication
import com.hyperresearch.android.data.local.ClaimEntity
import com.hyperresearch.android.data.local.ContradictionEntity
import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.FinalReportEntity
import com.hyperresearch.android.data.local.InvestigationEntity
import com.hyperresearch.android.data.local.McpConnectionLogEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.data.local.StepProgressEntity
import com.hyperresearch.android.data.local.VaultNoteEntity
import com.hyperresearch.android.data.repository.VaultMarkdownExporter
import com.hyperresearch.android.data.settings.AppSettings
import com.hyperresearch.android.data.settings.LlmProvider
import com.hyperresearch.android.engine.HubRankResult
import com.hyperresearch.android.engine.Modality
import com.hyperresearch.android.engine.PipelineTier
import com.hyperresearch.android.engine.VaultGraphRanker
import com.hyperresearch.android.mcp.McpForegroundService
import com.hyperresearch.android.mcp.McpServerStatus
import com.hyperresearch.android.security.WikiLinkParser
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class VaultLintIssue(
    val rule: String,
    val severity: String,
    val noteId: String,
    val message: String
)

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

    val allNotes: StateFlow<List<VaultNoteEntity>> = vaultRepo.observeAllNotes()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val vaultHubs: StateFlow<List<HubRankResult>> = allNotes
        .map { notes -> VaultGraphRanker.rankVaultNotes(notes).filter { it.inboundLinks > 0 || it.rank > 0.0 } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val noteBacklinksMap: StateFlow<Map<String, List<String>>> = allNotes
        .map { notes -> computeNoteBacklinks(notes) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyMap())

    val vaultLintIssues: StateFlow<List<VaultLintIssue>> = allNotes
        .map { notes -> computeVaultLintIssues(notes) }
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

    val selectedClaims: StateFlow<List<ClaimEntity>> = _selectedInvestigationId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else vaultRepo.observeClaims(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedContradictions: StateFlow<List<ContradictionEntity>> = _selectedInvestigationId
        .flatMapLatest { id -> if (id == null) flowOf(emptyList()) else vaultRepo.observeContradictions(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val selectedReport: StateFlow<FinalReportEntity?> = _selectedInvestigationId
        .flatMapLatest { id -> if (id == null) flowOf(null) else vaultRepo.observeReport(id) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    private val _statusBanner = MutableStateFlow<String?>(null)
    val statusBanner: StateFlow<String?> = _statusBanner.asStateFlow()

    private fun computeNoteBacklinks(notes: List<VaultNoteEntity>): Map<String, List<String>> {
        if (notes.isEmpty()) return emptyMap()
        val idById = notes.associateBy { it.id }
        val idByTitleLower = notes.mapNotNull { n ->
            n.title.trim().lowercase().takeIf { it.isNotEmpty() }?.let { it to n.id }
        }.toMap()
        val backlinks = HashMap<String, MutableList<String>>()
        for (src in notes) {
            val refs = WikiLinkParser.extractValidWikiLinks(src.body, deduplicate = true)
            for (ref in refs) {
                val targetId = when {
                    idById.containsKey(ref) -> ref
                    else -> idByTitleLower[ref.lowercase()]
                }
                if (targetId != null && targetId != src.id) {
                    backlinks.getOrPut(targetId) { mutableListOf() }.add(src.id)
                }
            }
        }
        return backlinks
    }

    private fun computeVaultLintIssues(notes: List<VaultNoteEntity>): List<VaultLintIssue> {
        if (notes.isEmpty()) return emptyList()
        val byId = notes.associateBy { it.id }
        val byTitleLower = notes.mapNotNull { n ->
            n.title.trim().lowercase().takeIf { it.isNotEmpty() }?.let { it to n }
        }.toMap()
        val inboundTargets = HashSet<String>()
        val outboundSources = HashSet<String>()
        val issues = mutableListOf<VaultLintIssue>()

        for (note in notes) {
            val refs = WikiLinkParser.extractValidWikiLinks(note.body, deduplicate = true)
            for (target in refs) {
                outboundSources.add(note.id)
                val resolved = byId[target] ?: byTitleLower[target.lowercase()]
                if (resolved != null) {
                    inboundTargets.add(resolved.id)
                    if (resolved.isRetracted) {
                        issues += VaultLintIssue(
                            rule = "retracted-citations",
                            severity = "warning",
                            noteId = note.id,
                            message = "Links to retracted source [[$target]]"
                        )
                    }
                } else {
                    issues += VaultLintIssue(
                        rule = "broken-links",
                        severity = "warning",
                        noteId = note.id,
                        message = "Broken link: [[$target]]"
                    )
                }
            }
        }

        for (note in notes) {
            if (note.title.isBlank()) {
                issues += VaultLintIssue("missing-title", "warning", note.id, "Missing title")
            }
            if (note.body.isBlank() || note.wordCount == 0) {
                issues += VaultLintIssue("empty-notes", "warning", note.id, "Empty note body")
            }
            if (note.tagsCsv.isBlank()) {
                issues += VaultLintIssue("missing-tags", "warning", note.id, "No tags")
            }
            if (note.summary.isBlank()) {
                issues += VaultLintIssue("missing-summary", "warning", note.id, "No summary")
            }
            if (note.isRetracted) {
                issues += VaultLintIssue("retracted-citations", "warning", note.id, "Note marked retracted")
            }
            if (note.id !in inboundTargets && note.id !in outboundSources) {
                issues += VaultLintIssue("orphaned-notes", "info", note.id, "No inbound/outbound wikilinks")
            }
        }
        return issues
    }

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

