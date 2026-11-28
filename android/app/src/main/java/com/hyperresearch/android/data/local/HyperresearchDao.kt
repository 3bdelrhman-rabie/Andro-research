package com.hyperresearch.android.data.local

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import kotlinx.coroutines.flow.Flow

@Dao
interface HyperresearchDao {
    @Query("SELECT * FROM investigations ORDER BY updatedAtEpochMs DESC")
    fun observeInvestigations(): Flow<List<InvestigationEntity>>

    @Query("SELECT * FROM investigations WHERE id = :id LIMIT 1")
    suspend fun getInvestigation(id: String): InvestigationEntity?

    @Query("SELECT * FROM investigations WHERE vaultTag = :vaultTag LIMIT 1")
    suspend fun getInvestigationByTag(vaultTag: String): InvestigationEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertInvestigation(investigation: InvestigationEntity)

    @Query("SELECT * FROM step_progress WHERE investigationId = :investigationId ORDER BY stepOrder ASC")
    fun observeStepProgress(investigationId: String): Flow<List<StepProgressEntity>>

    @Query("SELECT * FROM step_progress WHERE investigationId = :investigationId ORDER BY stepOrder ASC")
    suspend fun getStepProgress(investigationId: String): List<StepProgressEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertStepProgress(step: StepProgressEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSteps(steps: List<StepProgressEntity>)

    @Query("SELECT * FROM sources WHERE investigationId = :investigationId ORDER BY qualityScore DESC")
    fun observeSources(investigationId: String): Flow<List<SourceEntity>>

    @Query("SELECT * FROM sources WHERE investigationId = :investigationId ORDER BY qualityScore DESC")
    suspend fun getSourcesForInvestigation(investigationId: String): List<SourceEntity>

    @Query(
        """
        SELECT * FROM sources
        WHERE (:query = '' OR title LIKE '%' || :query || '%' OR summary LIKE '%' || :query || '%' OR rawBody LIKE '%' || :query || '%' OR doi LIKE '%' || :query || '%')
        ORDER BY qualityScore DESC
        LIMIT :limit
        """
    )
    suspend fun searchSources(query: String, limit: Int): List<SourceEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertSources(sources: List<SourceEntity>)

    @Query("SELECT * FROM extracted_quotes WHERE investigationId = :investigationId ORDER BY createdAtEpochMs ASC")
    fun observeQuotes(investigationId: String): Flow<List<ExtractedQuoteEntity>>

    @Query("SELECT * FROM extracted_quotes WHERE investigationId = :investigationId ORDER BY createdAtEpochMs ASC")
    suspend fun getQuotesForInvestigation(investigationId: String): List<ExtractedQuoteEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertQuotes(quotes: List<ExtractedQuoteEntity>)

    @Query("SELECT * FROM contradictions WHERE investigationId = :investigationId")
    fun observeContradictions(investigationId: String): Flow<List<ContradictionEntity>>

    @Query("SELECT * FROM contradictions WHERE investigationId = :investigationId")
    suspend fun getContradictionsForInvestigation(investigationId: String): List<ContradictionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertContradictions(contradictions: List<ContradictionEntity>)

    @Query("SELECT * FROM final_reports ORDER BY updatedAtEpochMs DESC")
    fun observeAllReports(): Flow<List<FinalReportEntity>>

    @Query("SELECT * FROM final_reports ORDER BY updatedAtEpochMs DESC")
    suspend fun getAllReports(): List<FinalReportEntity>

    @Query("SELECT * FROM final_reports WHERE investigationId = :investigationId LIMIT 1")
    fun observeReport(investigationId: String): Flow<FinalReportEntity?>

    @Query("SELECT * FROM final_reports WHERE investigationId = :investigationId LIMIT 1")
    suspend fun getReportForInvestigation(investigationId: String): FinalReportEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertReport(report: FinalReportEntity)

    @Query("SELECT * FROM sources WHERE url = :url LIMIT 1")
    suspend fun getSourceByUrl(url: String): SourceEntity?

    @Query("SELECT * FROM sources ORDER BY fetchedAtEpochMs DESC LIMIT :limit")
    suspend fun getAllSources(limit: Int): List<SourceEntity>

    @Query("SELECT * FROM vault_notes ORDER BY updatedAtEpochMs DESC")
    fun observeAllNotes(): Flow<List<VaultNoteEntity>>

    @Query("SELECT * FROM vault_notes ORDER BY updatedAtEpochMs DESC")
    suspend fun getAllNotes(): List<VaultNoteEntity>

    @Query("SELECT * FROM vault_notes WHERE id = :id LIMIT 1")
    suspend fun getNoteById(id: String): VaultNoteEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertNote(note: VaultNoteEntity)

    @Query("SELECT * FROM claims WHERE investigationId = :investigationId ORDER BY createdAtEpochMs ASC")
    fun observeClaims(investigationId: String): Flow<List<ClaimEntity>>

    @Query("SELECT * FROM claims WHERE investigationId = :investigationId ORDER BY createdAtEpochMs ASC")
    suspend fun getClaimsForInvestigation(investigationId: String): List<ClaimEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsertClaims(claims: List<ClaimEntity>)

    @Query("SELECT * FROM mcp_connection_logs ORDER BY id DESC LIMIT 120")
    fun observeMcpLogs(): Flow<List<McpConnectionLogEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertMcpLog(log: McpConnectionLogEntity)

    @Query("DELETE FROM mcp_connection_logs")
    suspend fun clearMcpLogs()
}

