package com.hyperresearch.android.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(tableName = "investigations")
data class InvestigationEntity(
    @PrimaryKey val id: String,
    val vaultTag: String,
    val query: String,
    val tier: String,
    val modality: String,
    val status: String,
    val currentStepCode: String,
    val currentStepTitle: String,
    val progressFraction: Float,
    val sourceCount: Int = 0,
    val contradictionCount: Int = 0,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

@Entity(
    tableName = "step_progress",
    primaryKeys = ["investigationId", "stepCode"],
    foreignKeys = [
        ForeignKey(
            entity = InvestigationEntity::class,
            parentColumns = ["id"],
            childColumns = ["investigationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("investigationId")]
)
data class StepProgressEntity(
    val investigationId: String,
    val stepCode: String,
    val stepOrder: Int,
    val stepTitle: String,
    val stageTitle: String,
    val status: String,
    val summary: String,
    val updatedAtEpochMs: Long
)

@Entity(
    tableName = "sources",
    foreignKeys = [
        ForeignKey(
            entity = InvestigationEntity::class,
            parentColumns = ["id"],
            childColumns = ["investigationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("investigationId"), Index("doi")]
)
data class SourceEntity(
    @PrimaryKey val id: String,
    val investigationId: String,
    val title: String,
    val url: String,
    val doi: String? = null,
    val year: Int? = null,
    val authors: String = "",
    val venue: String = "",
    val provider: String,
    val sourceTier: String,
    val utilityScore: Int? = null,
    val authorityScore: Double? = null,
    val centralityScore: Double? = null,
    val qualityScore: Double = 0.6,
    val isRetracted: Boolean = false,
    val summary: String = "",
    val rawBody: String = "",
    val untrustedWrappedBody: String = "",
    val fetchedAtEpochMs: Long,
    val independenceScore: Double = 1.0,
    val parentSourceId: String? = null,
    val oaUrl: String? = null,
    val oaSource: String? = null,
    val oaVersion: String? = null,
    val oaRecoveryKind: String? = null,
    val citationCount: Int? = null
)

@Entity(
    tableName = "extracted_quotes",
    foreignKeys = [
        ForeignKey(
            entity = InvestigationEntity::class,
            parentColumns = ["id"],
            childColumns = ["investigationId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = SourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("investigationId"), Index("sourceId")]
)
data class ExtractedQuoteEntity(
    @PrimaryKey val id: String,
    val investigationId: String,
    val sourceId: String,
    val quoteText: String,
    val claimContext: String,
    val verifiedInSource: Boolean = true,
    val createdAtEpochMs: Long
)

@Entity(
    tableName = "claims",
    foreignKeys = [
        ForeignKey(
            entity = InvestigationEntity::class,
            parentColumns = ["id"],
            childColumns = ["investigationId"],
            onDelete = ForeignKey.CASCADE
        ),
        ForeignKey(
            entity = SourceEntity::class,
            parentColumns = ["id"],
            childColumns = ["sourceId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("investigationId"), Index("sourceId")]
)
data class ClaimEntity(
    @PrimaryKey val id: String,
    val investigationId: String,
    val sourceId: String,
    val claim: String,
    val quotedSupport: String = "",
    val numbersJson: String = "[]",
    val confidence: String = "medium",
    val evidenceType: String = "empirical",
    val stanceTarget: String = "",
    val stance: String = "neutral",
    val scopeConditions: String = "",
    val verifiedInSource: Boolean = true,
    val createdAtEpochMs: Long
)

@Entity(
    tableName = "contradictions",
    foreignKeys = [
        ForeignKey(
            entity = InvestigationEntity::class,
            parentColumns = ["id"],
            childColumns = ["investigationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("investigationId")]
)
data class ContradictionEntity(
    @PrimaryKey val id: String,
    val investigationId: String,
    val topicLocus: String,
    val proponentClaim: String,
    val proponentSourceId: String,
    val opponentClaim: String,
    val opponentSourceId: String,
    val tensionSummary: String,
    val severity: String,
    val resolvedStatus: String = "OPEN"
)

@Entity(
    tableName = "final_reports",
    foreignKeys = [
        ForeignKey(
            entity = InvestigationEntity::class,
            parentColumns = ["id"],
            childColumns = ["investigationId"],
            onDelete = ForeignKey.CASCADE
        )
    ],
    indices = [Index("investigationId", unique = true)]
)
data class FinalReportEntity(
    @PrimaryKey val id: String,
    val investigationId: String,
    val title: String,
    val markdownContent: String,
    val wordCount: Int,
    val citationCount: Int,
    val citationDensityPer1k: Double,
    val shipGatePassed: Boolean,
    val shipGateNotes: String,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

@Entity(tableName = "mcp_connection_logs")
data class McpConnectionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val timestampEpochMs: Long,
    val direction: String,
    val method: String,
    val detail: String
)

@Entity(
    tableName = "vault_notes",
    indices = [Index("status"), Index("parent"), Index("doi")]
)
data class VaultNoteEntity(
    @PrimaryKey val id: String,
    val title: String,
    val body: String,
    val status: String = "draft",
    val noteType: String = "note",
    val tagsCsv: String = "",
    val parent: String = "",
    val summary: String = "",
    val sourceUrl: String = "",
    val doi: String? = null,
    val venue: String = "",
    val citationCount: Int = 0,
    val isRetracted: Boolean = false,
    val oaVersion: String = "",
    val wordCount: Int = 0,
    val createdAtEpochMs: Long,
    val updatedAtEpochMs: Long
)

