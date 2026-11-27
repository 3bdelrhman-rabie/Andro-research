package com.hyperresearch.android

import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.engine.CiteChecker
import com.hyperresearch.android.engine.CiteVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CiteCheckerTest {
    @Test
    fun `resolves numbered citation and passes matching numeric figure`() {
        val src = SourceEntity(
            id = "src-1",
            investigationId = "inv-1",
            title = "Solid-State Electrolyte Study",
            url = "https://doi.org/10.1000/sse-2025",
            doi = "10.1000/sse-2025",
            provider = "openalex",
            sourceTier = "institutional",
            summary = "Ceramic separators improved critical current density by 42% at 25C.",
            rawBody = "Ceramic separators improved critical current density by 42% at 25C.",
            fetchedAtEpochMs = 1000L
        )
        val quote = ExtractedQuoteEntity(
            id = "qt-1",
            investigationId = "inv-1",
            sourceId = "src-1",
            quoteText = "Ceramic separators improved critical current density by 42% at 25C.",
            claimContext = "Benchmark",
            createdAtEpochMs = 1000L
        )
        val report = """
            ## Synthesis
            Ceramic separators improved critical current density by 42% under ambient conditions [1].
            Fabricated claim without reference [9].

            ## Sources
            [1] Solid-State Electrolyte Study. https://doi.org/10.1000/sse-2025
        """.trimIndent()

        val findings = CiteChecker.verifyCitations(report, listOf(src), listOf(quote))
        assertEquals(2, findings.size)
        assertEquals(CiteVerdict.AUTO_PASS, findings[0].verdict)
        assertEquals(CiteVerdict.UNRESOLVED, findings[1].verdict)
        assertTrue(findings[1].reason == "no-sources-entry")
    }
}
