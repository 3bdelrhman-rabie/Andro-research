package com.hyperresearch.android.data.repository

import com.hyperresearch.android.data.local.ContradictionEntity
import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.FinalReportEntity
import com.hyperresearch.android.data.local.HyperresearchDao
import com.hyperresearch.android.data.local.InvestigationEntity
import com.hyperresearch.android.data.local.McpConnectionLogEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.data.local.StepProgressEntity
import kotlinx.coroutines.flow.Flow

class VaultRepository(private val dao: HyperresearchDao) {
    fun observeInvestigations(): Flow<List<InvestigationEntity>> = dao.observeInvestigations()
    fun observeStepProgress(investigationId: String): Flow<List<StepProgressEntity>> =
        dao.observeStepProgress(investigationId)
    fun observeSources(investigationId: String): Flow<List<SourceEntity>> =
        dao.observeSources(investigationId)
    fun observeQuotes(investigationId: String): Flow<List<ExtractedQuoteEntity>> =
        dao.observeQuotes(investigationId)
    fun observeContradictions(investigationId: String): Flow<List<ContradictionEntity>> =
        dao.observeContradictions(investigationId)
    fun observeAllReports(): Flow<List<FinalReportEntity>> = dao.observeAllReports()
    fun observeReport(investigationId: String): Flow<FinalReportEntity?> =
        dao.observeReport(investigationId)
    fun observeMcpLogs(): Flow<List<McpConnectionLogEntity>> = dao.observeMcpLogs()

    suspend fun getInvestigation(id: String): InvestigationEntity? = dao.getInvestigation(id)
    suspend fun getInvestigationByTag(tag: String): InvestigationEntity? = dao.getInvestigationByTag(tag)
    suspend fun upsertInvestigation(item: InvestigationEntity) = dao.upsertInvestigation(item)
    suspend fun upsertStep(step: StepProgressEntity) = dao.upsertStepProgress(step)
    suspend fun upsertSteps(steps: List<StepProgressEntity>) = dao.upsertSteps(steps)
    suspend fun getSteps(investigationId: String): List<StepProgressEntity> = dao.getStepProgress(investigationId)

    suspend fun saveSources(sources: List<SourceEntity>) = dao.upsertSources(sources)
    suspend fun getSources(investigationId: String): List<SourceEntity> = dao.getSourcesForInvestigation(investigationId)
    suspend fun searchVaultSources(query: String, limit: Int): List<SourceEntity> =
        dao.searchSources(query, limit.coerceIn(1, 200))

    suspend fun saveQuotes(quotes: List<ExtractedQuoteEntity>) = dao.upsertQuotes(quotes)
    suspend fun getQuotes(investigationId: String): List<ExtractedQuoteEntity> =
        dao.getQuotesForInvestigation(investigationId)

    suspend fun saveContradictions(contradictions: List<ContradictionEntity>) =
        dao.upsertContradictions(contradictions)
    suspend fun getContradictions(investigationId: String): List<ContradictionEntity> =
        dao.getContradictionsForInvestigation(investigationId)

    suspend fun saveReport(report: FinalReportEntity) = dao.upsertReport(report)
    suspend fun getReport(investigationId: String): FinalReportEntity? =
        dao.getReportForInvestigation(investigationId)

    suspend fun appendMcpLog(direction: String, method: String, detail: String) {
        dao.insertMcpLog(
            McpConnectionLogEntity(
                timestampEpochMs = System.currentTimeMillis(),
                direction = direction,
                method = method,
                detail = detail
            )
        )
    }

    suspend fun clearMcpLogs() = dao.clearMcpLogs()
}
