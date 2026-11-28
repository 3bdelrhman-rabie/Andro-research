package com.hyperresearch.android.engine

import com.hyperresearch.android.data.local.SourceEntity
import kotlin.math.ln
import kotlin.math.roundToInt

/**
 * Port of hyperresearch `core/quality.py` + `core/scholar.py` quality scoring.
 *
 * Weighted components (when present; missing authority/centrality renormalizes active weights):
 * - source_tier * 0.35
 * - utility_score * 0.30
 * - authority_score * 0.25 (vault-relative log1p(citation_count) percentile across DOI/citation-bearing sources)
 * - centrality_score * 0.10 (PageRank centrality in vault link graph)
 * Retracted works are floored at `RETRACTED_FLOOR = 0.05`.
 */
object QualityScorer {
    const val RETRACTED_FLOOR = 0.05

    fun tierToNumeric(tier: String?): Double = when (tier?.trim()?.lowercase()) {
        "ground_truth", "primary" -> 1.0
        "institutional" -> 0.85
        "practitioner" -> 0.70
        "unknown" -> 0.60
        "secondary" -> 0.60
        "commentary" -> 0.40
        else -> 0.50
    }

    /**
     * Legacy/direct single-source helper retained for unit-test compatibility.
     */
    fun computeAuthorityScore(citationCount: Int?): Double {
        if (citationCount == null || citationCount <= 0) return if (citationCount == 0) 0.0 else 0.5
        val logVal = ln(1.0 + citationCount.toDouble())
        val norm = ln(1.0 + 10_000.0)
        return (logVal / norm).coerceIn(0.0, 1.0)
    }

    /**
     * Exact port of `core/quality.py:compute_authority_scores`:
     * Vault-relative percentile of `log1p(citation_count)` across all sources that report citations.
     * Sources without `citationCount` get `null` so `computeQualityScoreRenormalized` skips authority
     * weight instead of substituting a fake 0.5 prior.
     */
    fun computeVaultAuthorityScores(sources: List<SourceEntity>): Map<String, Double?> {
        val withCounts = sources.filter { it.citationCount != null && it.citationCount >= 0 }
        if (withCounts.isEmpty()) return sources.associate { it.id to null }

        val logs = withCounts.associate { it.id to ln(1.0 + it.citationCount!!.toDouble()) }
        val sortedLogs = logs.values.sorted()
        val n = sortedLogs.size

        val result = HashMap<String, Double?>(sources.size)
        for (src in sources) {
            val l = logs[src.id]
            if (l == null) {
                result[src.id] = null
            } else if (n == 1) {
                result[src.id] = if (src.citationCount!! > 0) 1.0 else 0.0
            } else {
                // Percentile rank (average tie position / (n - 1)) matching Python quality.py
                var below = 0
                var equal = 0
                for (v in sortedLogs) {
                    if (v < l) below++ else if (v == l) equal++
                }
                val avgRank = below + (equal - 1) / 2.0
                result[src.id] = (avgRank / (n - 1).toDouble()).coerceIn(0.0, 1.0)
            }
        }
        return result
    }

    /**
     * Exact weighted composite score with renormalization over non-null components.
     */
    fun computeQualityScoreRenormalized(
        sourceTier: String?,
        utilityScore: Double?,
        authorityScore: Double?,
        centralityScore: Double?,
        isRetracted: Boolean
    ): Double {
        var weightedSum = 0.0
        var activeWeight = 0.0

        val tierScore = tierToNumeric(sourceTier)
        weightedSum += tierScore * 0.35
        activeWeight += 0.35

        if (utilityScore != null) {
            val normalizedUtility = if (utilityScore > 1.0) utilityScore / 18.0 else utilityScore
            weightedSum += normalizedUtility.coerceIn(0.0, 1.0) * 0.30
            activeWeight += 0.30
        }
        if (authorityScore != null) {
            weightedSum += authorityScore.coerceIn(0.0, 1.0) * 0.25
            activeWeight += 0.25
        }
        if (centralityScore != null) {
            weightedSum += centralityScore.coerceIn(0.0, 1.0) * 0.10
            activeWeight += 0.10
        }

        val raw = if (activeWeight > 0.0) weightedSum / activeWeight else 0.5
        val rounded = (raw * 1000.0).roundToInt() / 1000.0
        return if (isRetracted) minOf(rounded, RETRACTED_FLOOR) else rounded
    }

    /**
     * Signature preserved for backward compatibility with existing callers/tests.
     */
    fun computeQualityScore(
        sourceTier: String?,
        utilityScore: Double,
        authorityScore: Double,
        centralityScore: Double,
        isRetracted: Boolean
    ): Double = computeQualityScoreRenormalized(
        sourceTier = sourceTier,
        utilityScore = utilityScore,
        authorityScore = authorityScore,
        centralityScore = centralityScore,
        isRetracted = isRetracted
    )

    fun computeQualityScore(
        sourceTier: SourceTier,
        utilityScore: Int?,
        authorityScore: Double?,
        centralityScore: Double?,
        isRetracted: Boolean
    ): Double = computeQualityScoreRenormalized(
        sourceTier = sourceTier.key,
        utilityScore = utilityScore?.toDouble(),
        authorityScore = authorityScore,
        centralityScore = centralityScore,
        isRetracted = isRetracted
    )

    /**
     * Recompute quality scores for an entire investigation corpus using vault-relative citation percentiles
     * and computed graph centrality ranks.
     */
    fun recomputeCorpusScores(
        sources: List<SourceEntity>,
        centralityBySourceId: Map<String, Double> = emptyMap()
    ): List<SourceEntity> {
        val authorities = computeVaultAuthorityScores(sources)
        return sources.map { src ->
            val auth = authorities[src.id]
            val cent = centralityBySourceId[src.id]
            val quality = computeQualityScoreRenormalized(
                sourceTier = src.sourceTier,
                utilityScore = src.utilityScore?.toDouble(),
                authorityScore = auth,
                centralityScore = cent,
                isRetracted = src.isRetracted
            )
            src.copy(
                authorityScore = auth ?: 0.5,
                centralityScore = cent ?: 0.0,
                qualityScore = quality
            )
        }
    }
}
