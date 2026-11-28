package com.hyperresearch.android

import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.engine.PipelineTier
import com.hyperresearch.android.engine.ShipGateValidator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShipGateValidatorTest {
    private val validSource = SourceEntity(
        id = "src-1",
        investigationId = "inv-1",
        title = "Battery Cathode Benchmark",
        url = "https://example.org/cathode-2025",
        provider = "openalex",
        sourceTier = "institutional",
        summary = "Nickel-rich layered cathodes retained 92% capacity across 500 cycles.",
        rawBody = "Nickel-rich layered cathodes retained 92% capacity across 500 cycles in sealed coin cells.",
        fetchedAtEpochMs = 1000L
    )

    private val retractedSource = SourceEntity(
        id = "src-ret",
        investigationId = "inv-1",
        title = "Retracted Preprint",
        url = "https://example.org/retracted-2024",
        provider = "crossref",
        sourceTier = "peer_reviewed",
        isRetracted = true,
        summary = "Unverified room-temperature claim.",
        rawBody = "Unverified room-temperature claim.",
        fetchedAtEpochMs = 1000L
    )

    @Test
    fun `counts grouped numbered citations individually (#202) and exempts retracted cite when acknowledged within 200 chars`() {
        val fillerWords = "layered cathode chemistry exhibits stable cycling performance under controlled thermal envelopes "
        val repeated = List(28) { fillerWords }.joinToString(" ")
        val report = """
            ## Executive Summary
            Nickel-rich layered cathodes retained 92% capacity across 500 cycles [1, 2].
            Note that [2] was later retracted due to calibration drift, though its methodology remains instructive [1].
            $repeated [1, 2].

            ## Sources
            [1] Battery Cathode Benchmark. https://example.org/cathode-2025
            [2] Retracted Preprint. https://example.org/retracted-2024
        """.trimIndent()
        val quote = ExtractedQuoteEntity(
            id = "q-1",
            investigationId = "inv-1",
            sourceId = "src-1",
            quoteText = "Nickel-rich layered cathodes retained 92% capacity across 500 cycles",
            claimContext = "Cycling",
            createdAtEpochMs = 1000L
        )

        val result = ShipGateValidator.evaluate(
            reportText = report,
            sources = listOf(validSource, retractedSource),
            quotes = listOf(quote),
            tier = PipelineTier.LIGHT
        )
        assertEquals(0, result.retractedCitations)
        assertTrue(result.citationCount >= 6)
        assertTrue(result.passed)
    }

    @Test
    fun `detects scaffold section leak and supports CJK spaceless linear blend (#71)`() {
        val cjkText = "镍钴锰三元正极材料在高电压条件下表现出显著的界面副反应与晶格氧释放现象因此表面包覆改性至关重要"
        val effWords = ShipGateValidator.effectiveWordCount(cjkText)
        assertTrue(effWords > 10.0)

        val leakedReport = """
            ## User Prompt (VERBATIM)
            Compare cathode coatings.

            ## Synthesis
            Short text [1].

            ## Sources
            [1] Battery Cathode Benchmark. https://example.org/cathode-2025
        """.trimIndent()
        val gate = ShipGateValidator.evaluate(leakedReport, listOf(validSource), emptyList(), PipelineTier.LIGHT)
        assertFalse(gate.passed)
        assertTrue(gate.failures.any { it.contains("Scaffold section leaked") })
    }
}
