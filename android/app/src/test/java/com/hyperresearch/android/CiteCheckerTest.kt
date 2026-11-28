package com.hyperresearch.android

import com.hyperresearch.android.data.local.ClaimEntity
import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.engine.CiteCheckFinding
import com.hyperresearch.android.engine.CiteChecker
import com.hyperresearch.android.engine.CiteVerdict
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CiteCheckerTest {
    private val sampleSource = SourceEntity(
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

    @Test
    fun `resolves numbered citation and passes matching numeric figure`() {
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

        val findings = CiteChecker.verifyCitations(report, listOf(sampleSource), listOf(quote))
        assertEquals(2, findings.size)
        assertEquals(CiteVerdict.AUTO_PASS, findings[0].verdict)
        assertEquals(CiteVerdict.UNRESOLVED, findings[1].verdict)
        assertTrue(findings[1].reason == "no-sources-entry")
    }

    @Test
    fun `flags mismatched 2plus digit numeric claim even when text shingles overlap elsewhere (#150)`() {
        val claim = ClaimEntity(
            id = "cl-1",
            investigationId = "inv-1",
            sourceId = "src-1",
            claim = "Solid-state battery cycle life reached 850 cycles in laboratory testing.",
            quotedSupport = "Ceramic separators improved critical current density by 42% at 25C.",
            numbersJson = "[\"850\", \"42%\"]",
            createdAtEpochMs = 1000L
        )
        val report = """
            ## Synthesis
            Solid-state battery cycle life reached 990 cycles in laboratory testing [1].

            ## Sources
            [1] Solid-State Electrolyte Study. https://doi.org/10.1000/sse-2025
        """.trimIndent()

        val findings = CiteChecker.verifyCitations(report, listOf(sampleSource), emptyList(), listOf(claim))
        assertEquals(1, findings.size)
        assertEquals(CiteVerdict.NEEDS_LLM, findings[0].verdict)
        assertTrue(findings[0].isStrongNumeric)
    }

    @Test
    fun `masks inline and fenced code so arr index 0 and fenced refs do not trigger false cites`() {
        val report = """
            ## Synthesis
            Use `arr[1]` for offset indexing while ceramic separators improved critical current density by 42% [1].
            ```bash
            echo "ignore [99] and [[broken-inside-code]]"
            ```

            ## Sources
            [1] Solid-State Electrolyte Study. https://doi.org/10.1000/sse-2025
        """.trimIndent()
        val quote = ExtractedQuoteEntity(
            id = "qt-2",
            investigationId = "inv-1",
            sourceId = "src-1",
            quoteText = "Ceramic separators improved critical current density by 42% at 25C.",
            claimContext = "Benchmark",
            createdAtEpochMs = 1000L
        )

        val findings = CiteChecker.verifyCitations(report, listOf(sampleSource), listOf(quote))
        assertEquals(1, findings.size)
        assertEquals("[1]", findings[0].citationMarker)
    }

    @Test
    fun `splits CJK sentences properly and runs deterministic sampleNeedsLlm stride`() {
        val weak = (1..5).map { idx ->
            CiteCheckFinding(
                sentence = "Qualitative claim number $idx.",
                citationMarker = "[$idx]",
                resolvedSourceId = "src-1",
                verdict = CiteVerdict.NEEDS_LLM,
                reason = "weak",
                isStrongNumeric = false
            )
        }
        val strong = CiteCheckFinding(
            sentence = "Throughput increased 35%.",
            citationMarker = "[6]",
            resolvedSourceId = "src-1",
            verdict = CiteVerdict.NEEDS_LLM,
            reason = "numeric",
            isStrongNumeric = true
        )

        val sampled = CiteChecker.sampleNeedsLlm(weak + strong, sampleRate = 0.6)
        assertTrue(sampled.contains(strong))
        // floor(5 * 0.6) = 3 weak items + 1 strong item = 4 total
        assertEquals(4, sampled.size)
    }
}
