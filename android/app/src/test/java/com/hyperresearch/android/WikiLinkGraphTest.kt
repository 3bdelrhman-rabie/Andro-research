package com.hyperresearch.android

import com.hyperresearch.android.data.local.VaultNoteEntity
import com.hyperresearch.android.engine.VaultGraphRanker
import com.hyperresearch.android.security.WikiLinkParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class WikiLinkGraphTest {
    @Test
    fun `filters footnotes, shell snippets, doc refs, and markdown links while keeping valid wikilinks`() {
        val md = """
            Real note link [[transformer-scaling|Scaling Laws]] and [[moe-routing]].
            Ignore markdown link [[Paper Label]](https://example.com) and inline `[[bash-var]]`.
            Ignore footnotes [[12]], [[iv]], [[fig-2]], [[{template}]], [[../escape]], [[-n "${'$'}x"]].
            ```bash
            if [[ -n "${'$'}KEY" ]]; then echo [[inside-fence]]; fi
            ```
        """.trimIndent()

        val links = WikiLinkParser.extractValidWikiLinks(md)
        assertEquals(listOf("transformer-scaling", "moe-routing"), links)
        assertFalse(WikiLinkParser.isValidWikiLinkTarget("100"))
        assertFalse(WikiLinkParser.isValidWikiLinkTarget("fig-1"))
        assertTrue(WikiLinkParser.isValidWikiLinkTarget("transformer-scaling"))
    }

    @Test
    fun `computes iterative PageRank and excludes stub notes`() {
        val notes = listOf(
            VaultNoteEntity(
                id = "hub-note",
                title = "Core Hub",
                body = "Foundational concepts.",
                createdAtEpochMs = 1L,
                updatedAtEpochMs = 1L
            ),
            VaultNoteEntity(
                id = "spoke-a",
                title = "Spoke A",
                body = "Builds on [[hub-note]] and [[spoke-b]].",
                createdAtEpochMs = 2L,
                updatedAtEpochMs = 2L
            ),
            VaultNoteEntity(
                id = "spoke-b",
                title = "Spoke B",
                body = "Directly cites [[hub-note]].",
                createdAtEpochMs = 3L,
                updatedAtEpochMs = 3L
            ),
            VaultNoteEntity(
                id = "stub-note",
                title = "Stub",
                body = "Stub for [[hub-note]]",
                createdAtEpochMs = 4L,
                updatedAtEpochMs = 4L
            )
        )

        val ranked = VaultGraphRanker.rankVaultNotes(notes)
        assertEquals(3, ranked.size)
        assertEquals("hub-note", ranked.first().noteId)
        assertEquals(1.0, ranked.first().rank, 0.0001)
        assertEquals(2, ranked.first().inboundLinks)
    }
}
