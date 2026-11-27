package com.hyperresearch.android.engine

import kotlin.math.ln

/**
 * Source quality composite scoring matching hyperresearch/core/quality.py:
 * - tier_weight (0.35)
 * - utility_score / 18.0 (0.20)
 * - authority_score (0.25)
 * - centrality_score (0.20)
 * Retracted sources floor to 0.05 regardless of authority or citation count.
 */
object QualityScorer {
    private const val W_TIER = 0.35
    private const val W_UTILITY = 0.20
    private const val W_AUTHORITY = 0.25
    private const val W_CENTRALITY = 0.20
    const val RETRACTED_FLOOR = 0.05

    fun computeAuthorityScore(citationCount: Int?): Double {
        if (citationCount == null || citationCount <= 0) return 0.5
        // Smooth log saturation matching scholarly authority scaling: log10(1 + cites) / 4 clamped [0.1, 1.0]
        val scaled = ln(1.0 + citationCount.toDouble()) / ln(10001.0)
        return scaled.coerceIn(0.10, 1.0)
    }

    fun computeQualityScore(
        sourceTier: SourceTier,
        utilityScore: Int?,
        authorityScore: Double?,
        centralityScore: Double?,
        isRetracted: Boolean
    ): Double {
        if (isRetracted) return RETRACTED_FLOOR

        var weightedSum = 0.0
        var totalWeight = 0.0

        weightedSum += W_TIER * sourceTier.weight
        totalWeight += W_TIER

        if (utilityScore != null && utilityScore >= 0) {
            val normalizedUtility = (utilityScore.toDouble() / 18.0).coerceIn(0.0, 1.0)
            weightedSum += W_UTILITY * normalizedUtility
            totalWeight += W_UTILITY
        }

        if (authorityScore != null) {
            weightedSum += W_AUTHORITY * authorityScore.coerceIn(0.0, 1.0)
            totalWeight += W_AUTHORITY
        }

        if (centralityScore != null) {
            weightedSum += W_CENTRALITY * centralityScore.coerceIn(0.0, 1.0)
            totalWeight += W_CENTRALITY
        }

        return if (totalWeight > 0.0) {
            (weightedSum / totalWeight).coerceIn(0.0, 1.0)
        } else {
            sourceTier.weight
        }
    }
}
