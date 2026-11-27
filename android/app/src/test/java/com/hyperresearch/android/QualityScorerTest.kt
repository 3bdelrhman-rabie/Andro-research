package com.hyperresearch.android

import com.hyperresearch.android.engine.QualityScorer
import com.hyperresearch.android.engine.SourceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class QualityScorerTest {
    @Test
    fun `retracted sources floor to 0_05 regardless of authority`() {
        val score = QualityScorer.computeQualityScore(
            sourceTier = SourceTier.GROUND_TRUTH,
            utilityScore = 18,
            authorityScore = 1.0,
            centralityScore = 1.0,
            isRetracted = true
        )
        assertEquals(0.05, score, 0.0001)
    }

    @Test
    fun `ground truth outranks commentary with identical signals`() {
        val groundTruth = QualityScorer.computeQualityScore(SourceTier.GROUND_TRUTH, 14, 0.8, 0.6, false)
        val commentary = QualityScorer.computeQualityScore(SourceTier.COMMENTARY, 14, 0.8, 0.6, false)
        assertTrue(groundTruth > commentary)
    }
}
