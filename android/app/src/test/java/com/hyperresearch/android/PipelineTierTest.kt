package com.hyperresearch.android

import com.hyperresearch.android.engine.PipelineStep
import com.hyperresearch.android.engine.PipelineTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class PipelineTierTest {
    @Test
    fun `light tier executes exact 5 steps matching hyperresearch profiles`() {
        assertEquals(
            listOf(
                PipelineStep.STEP_1_DECOMPOSE,
                PipelineStep.STEP_2_WIDTH_SWEEP,
                PipelineStep.STEP_10_TRIPLE_DRAFT,
                PipelineStep.STEP_15_POLISH,
                PipelineStep.STEP_16_READABILITY_AUDIT
            ),
            PipelineTier.LIGHT.steps
        )
    }

    @Test
    fun `full tier includes all 16 steps plus 14_5 cite check in ascending order`() {
        val orders = PipelineTier.FULL.steps.map { it.stepOrder }
        assertEquals(17, orders.size)
        assertEquals(orders.sorted(), orders)
        assertTrue(PipelineTier.FULL.steps.contains(PipelineStep.STEP_14_5_CITE_CHECK))
    }
}
