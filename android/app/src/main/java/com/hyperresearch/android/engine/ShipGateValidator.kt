package com.hyperresearch.android.engine

import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.SourceEntity

/**
 * Ship Gate validator matching hyperresearch/core/runs.py verification rules:
 * - Citation density >= 9.0 references per 1,000 words
 * - Zero retracted citations
 * - Zero unresolved citations
 * - Quote integrity: inline verbatim quotes (>= 6 words) must exist inside vault quotes/bodies
 */
object ShipGateValidator {
    private const val MIN_CITATION_DENSITY_PER_1K = 9.0
    private val QUOTE_RE = Regex(""""([^"\n]{24,})"""")
    private val CITE_MARKER_RE = Regex("""(\[\d{1,3}(?:\s*,\s*\d{1,3})*]|\[\[[a-zA-Z0-9._-]+(?:\|[^]]+)?]])""")

    fun evaluate(
        reportText: String,
        sources: List<SourceEntity>,
        quotes: List<ExtractedQuoteEntity>,
        tier: PipelineTier
    ): ShipGateResult {
        val body = reportText.split(Regex("""^##\s+(Sources|References)\b""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE)), limit = 2)
            .firstOrNull().orEmpty()

        val words = body.trim().split(Regex("""\s+""")).filter { it.isNotBlank() }
        val wordCount = words.size
        val citationMarkers = CITE_MARKER_RE.findAll(body).count()
        val density = if (wordCount > 0) (citationMarkers * 1000.0) / wordCount else 0.0

        val citeFindings = CiteChecker.verifyCitations(reportText, sources, quotes)
        val unresolved = citeFindings.count { it.verdict == CiteVerdict.UNRESOLVED }
        val retracted = citeFindings.count { it.reason.contains("retracted", ignoreCase = true) }

        val vaultCorpus = buildString {
            sources.forEach {
                append(it.rawBody.lowercase()).append('\n')
                append(it.summary.lowercase()).append('\n')
            }
            quotes.forEach { append(it.quoteText.lowercase()).append('\n') }
        }

        val inlineQuotes = QUOTE_RE.findAll(body)
            .map { it.groupValues[1].trim() }
            .filter { it.split(Regex("""\s+""")).size >= 6 }
            .toList()

        val unverifiedQuotes = inlineQuotes.count { q ->
            val normalized = q.lowercase().replace(Regex("""\s+"""), " ")
            val normalizedCorpus = vaultCorpus.replace(Regex("""\s+"""), " ")
            !normalizedCorpus.contains(normalized)
        }

        val failures = mutableListOf<String>()
        val minWords = if (tier == PipelineTier.LIGHT) 250 else 600
        if (wordCount < minWords) {
            failures += "Report body too short ($wordCount words < $minWords minimum for ${tier.label})"
        }
        if (density < MIN_CITATION_DENSITY_PER_1K) {
            failures += "Citation density ${"%.1f".format(density)}/1k words below $MIN_CITATION_DENSITY_PER_1K floor"
        }
        if (unresolved > 0) {
            failures += "$unresolved unresolved citation marker(s) missing from vault or ## Sources"
        }
        if (retracted > 0) {
            failures += "$retracted citation(s) point to retracted sources"
        }
        if (unverifiedQuotes > 0) {
            failures += "$unverifiedQuotes verbatim quote(s) failed vault integrity verification"
        }

        return ShipGateResult(
            passed = failures.isEmpty(),
            wordCount = wordCount,
            citationCount = citationMarkers,
            citationDensityPer1kWords = density,
            unresolvedCitations = unresolved,
            retractedCitations = retracted,
            unverifiedQuotes = unverifiedQuotes,
            failures = failures
        )
    }
}
