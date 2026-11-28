package com.hyperresearch.android

import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.engine.IndependenceAuditor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class IndependenceAuditorTest {
    @Test
    fun `canonicalUrl strips www, trailing slash, and tracking query parameters`() {
        val a = IndependenceAuditor.canonicalUrl("http://www.example.com/articles/quantum/?utm_source=x&id=42&fbclid=abc/")
        val b = IndependenceAuditor.canonicalUrl("https://example.com/articles/quantum?id=42")
        assertEquals(b, a)
    }

    @Test
    fun `clusters syndicated wire articles and canonical duplicates with 1_div_N weight on non-root members`() {
        val wireBody = "(Reuters) - Global lithium carbonate spot prices fell for a third consecutive quarter after new brine extraction projects ramped capacity across South America and Western Australia."
        val s1 = SourceEntity(
            id = "s-root",
            investigationId = "inv-1",
            title = "Reuters Wire Original",
            url = "https://reuters.com/markets/lithium-prices?utm_medium=social",
            provider = "tavily",
            sourceTier = "news",
            rawBody = wireBody,
            fetchedAtEpochMs = 1000L
        )
        val s2 = SourceEntity(
            id = "s-mirror-1",
            investigationId = "inv-1",
            title = "Yahoo Finance Mirror",
            url = "https://finance.yahoo.com/news/lithium-prices",
            provider = "brave",
            sourceTier = "news",
            rawBody = wireBody,
            fetchedAtEpochMs = 2000L
        )
        val s3 = SourceEntity(
            id = "s-canon-dup",
            investigationId = "inv-1",
            title = "Reuters Wire Tracking Copy",
            url = "http://www.reuters.com/markets/lithium-prices/?ref=home",
            provider = "serper",
            sourceTier = "news",
            rawBody = "Short teaser referencing lithium spot prices.",
            fetchedAtEpochMs = 3000L
        )

        val audit = IndependenceAuditor.audit(listOf(s1, s2, s3))
        assertEquals(1.0, audit.weightsBySourceId["s-root"] ?: 0.0, 0.0001)
        assertEquals(1.0 / 3.0, audit.weightsBySourceId["s-mirror-1"] ?: 0.0, 0.001)
        assertEquals(1.0 / 3.0, audit.weightsBySourceId["s-canon-dup"] ?: 0.0, 0.001)
        assertTrue(audit.effectiveCount(listOf("s-root", "s-mirror-1", "s-canon-dup")) < 2.0)
    }
}
