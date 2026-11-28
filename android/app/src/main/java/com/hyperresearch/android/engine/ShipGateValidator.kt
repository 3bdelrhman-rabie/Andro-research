package com.hyperresearch.android.engine

import com.hyperresearch.android.data.local.ClaimEntity
import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.security.WikiLinkParser
import kotlin.math.roundToInt

/**
 * Ship Gate & Lint validator matching `hyperresearch/core/runs.py` and `cli/lint.py`:
 * - Script-neutral effective word count & linear blend across `_SPACELESS_BLEND_BAND` (0.2..0.4, #71)
 * - Grouped marker citation counting `[7, 12]` = 2 + `WIKI_LINK_RE` on code-masked body (#202)
 * - Citation density >= 9.0 references per 1,000 effective words
 * - Retracted citations exemption when `"retract"` appears within ±200 chars of the marker
 * - Quote integrity matching straight + curly quotes >= 5 words inside vault text
 * - Scaffold leak checks (`## User Prompt (VERBATIM` + `SCAFFOLD_ONLY_SECTION_HEADERS` + inline scaffold leaks)
 * - Non-blocking `numeric-consistency` warnings
 */
object ShipGateValidator {
    private const val MIN_CITATION_DENSITY_PER_1K = 9.0
    private const val SPACELESS_RUN_MIN_CHARS = 15
    private const val SPACELESS_BLEND_LOW = 0.2
    private const val SPACELESS_BLEND_HIGH = 0.4
    private const val DEFAULT_CHARS_PER_WORD = 3.0

    private val SOURCES_HEADER_RE = Regex("""^##\s+(Sources|References)\b""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val QUOTE_SPAN_RE = Regex("""["\u201c]([^"\u201c\u201d\n]{1,600}?)["\u201d]""")
    private val NUMBERED_CITE_GROUP_RE = Regex("""\[(\d{1,3}(?:\s*,\s*\d{1,3})*)]""")
    private val REPORT_NUMBER_RE = Regex("""(?<![A-Za-z0-9._-])(?:\d[\d,]*\.\d+%?|\d[\d,]{3,}%?|\d[\d,]*%)(?![A-Za-z0-9_-])""")
    private val PUNCT_NORM_RE = Regex("""[^\p{L}\p{N}\s]""")
    private val INLINE_SCAFFOLD_RE = Regex(
        """\b(?:locus\s+\d+|tension\s+\d+|comparisons\.md|width\s+corpus|critics?\s+findings?|hyperresearch)\b""",
        RegexOption.IGNORE_CASE
    )
    private val SCAFFOLD_SECTION_HEADERS = listOf(
        "## User Prompt (VERBATIM",
        "## Run directives",
        "## Verification checklist",
        "## Layer "
    )

    fun spacelessRatio(text: String): Double {
        if (text.isEmpty()) return 0.0
        val tokens = text.trim().split(Regex("""\s+""")).filter { it.isNotEmpty() }
        var nonAsciiInLongRuns = 0
        for (token in tokens) {
            if (token.length >= SPACELESS_RUN_MIN_CHARS) {
                for (ch in token) {
                    if (ch.code > 0x7F) nonAsciiInLongRuns++
                }
            }
        }
        return nonAsciiInLongRuns.toDouble() / text.length.toDouble()
    }

    fun spacelessWeight(text: String): Double {
        val ratio = spacelessRatio(text)
        return ((ratio - SPACELESS_BLEND_LOW) / (SPACELESS_BLEND_HIGH - SPACELESS_BLEND_LOW)).coerceIn(0.0, 1.0)
    }

    fun effectiveWordCount(text: String, charsPerWord: Double = DEFAULT_CHARS_PER_WORD): Double {
        val w = spacelessWeight(text)
        val splitWords = text.trim().split(Regex("""\s+""")).count { it.isNotBlank() }.toDouble()
        val charWords = text.length.toDouble() / charsPerWord
        return (1.0 - w) * splitWords + w * charWords
    }

    private fun normalizeForQuoteMatch(text: String): String =
        NUMBERED_CITE_GROUP_RE.replace(text, " ")
            .lowercase()
            .replace(PUNCT_NORM_RE, " ")
            .replace(Regex("""\s+"""), " ")
            .trim()

    fun evaluate(
        reportText: String,
        sources: List<SourceEntity>,
        quotes: List<ExtractedQuoteEntity>,
        tier: PipelineTier,
        claims: List<ClaimEntity> = emptyList(),
        responseFormat: ResponseFormat = if (tier == PipelineTier.LIGHT) ResponseFormat.SHORT else ResponseFormat.STRUCTURED,
        requiredHeadings: List<String> = emptyList()
    ): ShipGateResult {
        val citedBody = reportText.split(SOURCES_HEADER_RE, limit = 2).firstOrNull().orEmpty()
        val maskedBody = WikiLinkParser.maskCode(citedBody)

        val effWordsFloat = effectiveWordCount(citedBody)
        val effectiveWords = effWordsFloat.roundToInt()

        // #202: Count grouped [7, 12] individually + valid [[wikilinks]] outside code
        val numberedCites = NUMBERED_CITE_GROUP_RE.findAll(maskedBody).sumOf { match ->
            match.groupValues[1].split(',').count { it.trim().isNotEmpty() }
        }
        val wikiCites = WikiLinkParser.WIKI_LINK_RE.findAll(maskedBody)
            .count { WikiLinkParser.isValidWikiLinkTarget(it.groupValues[1]) }
        val totalCitations = numberedCites + wikiCites
        val density = if (effWordsFloat > 0.0) (totalCitations * 1000.0) / maxOf(1.0, effWordsFloat) else 0.0

        val citeFindings = CiteChecker.verifyCitations(reportText, sources, quotes, claims)
        val unresolved = citeFindings.count { it.verdict == CiteVerdict.UNRESOLVED }

        // Retracted citations: exempt if "retract" is explicitly acknowledged within +-200 chars around marker
        val retractedFindings = citeFindings.filter { it.reason.contains("retracted", ignoreCase = true) }
        val retractedUnacknowledged = retractedFindings.count { finding ->
            !isRetractionAcknowledgedNearMarker(citedBody, finding.citationMarker)
        }

        // Quote integrity: >= 5 words inside straight or curly quotes normalized across vault sources/quotes/claims
        val vaultCorpusNorm = normalizeForQuoteMatch(
            buildString {
                sources.forEach {
                    append(it.rawBody).append(' ')
                    append(it.summary).append(' ')
                    append(it.title).append(' ')
                }
                quotes.forEach { append(it.quoteText).append(' ') }
                claims.forEach {
                    append(it.claim).append(' ')
                    append(it.quotedSupport).append(' ')
                }
            }
        )

        val inlineQuotes = QUOTE_SPAN_RE.findAll(maskedBody)
            .map { it.groupValues[1].trim() }
            .filter { NUMBERED_CITE_GROUP_RE.replace(it, "").trim().split(Regex("""\s+""")).count { w -> w.isNotBlank() } >= 5 }
            .toList()

        val unverifiedQuotes = inlineQuotes.count { q ->
            val qNorm = normalizeForQuoteMatch(q)
            qNorm.isNotBlank() && !vaultCorpusNorm.contains(qNorm)
        }

        val failures = mutableListOf<String>()
        val warnings = mutableListOf<String>()

        val minWords = if (tier == PipelineTier.LIGHT) 250 else (responseFormat.wordRange.first * 0.8).roundToInt().coerceAtLeast(600)
        val maxWords = (responseFormat.wordRange.last * 1.2).roundToInt()

        if (effectiveWords < minWords) {
            failures += "Report body too short ($effectiveWords effective words < $minWords minimum for ${tier.label})"
        }
        if (effectiveWords > maxWords) {
            failures += "Report body exceeds ceiling ($effectiveWords effective words > $maxWords maximum for ${responseFormat.cliName})"
        }
        if (density < MIN_CITATION_DENSITY_PER_1K) {
            failures += "Citation density ${"%.1f".format(density)}/1k words below $MIN_CITATION_DENSITY_PER_1K floor"
        }
        if (unresolved > 0) {
            failures += "$unresolved unresolved citation marker(s) missing from vault or ## Sources"
        }
        if (retractedUnacknowledged > 0) {
            failures += "$retractedUnacknowledged unacknowledged citation(s) point to retracted sources"
        }
        if (unverifiedQuotes > 0) {
            failures += "$unverifiedQuotes verbatim quote(s) failed vault integrity verification"
        }

        val leakedScaffold = SCAFFOLD_SECTION_HEADERS.filter { reportText.contains(it, ignoreCase = true) }
        if (leakedScaffold.isNotEmpty()) {
            failures += "Scaffold section leaked into report: ${leakedScaffold.joinToString(", ")}"
        }

        val missingHeadings = requiredHeadings.filter { !reportText.contains(it) }
        if (missingHeadings.isNotEmpty()) {
            failures += "Required headings missing: ${missingHeadings.joinToString(", ")}"
        }

        // Non-blocking lint warnings: inline scaffold leaks & numeric-consistency
        val inlineLeaks = INLINE_SCAFFOLD_RE.findAll(maskedBody).map { it.value }.distinct().toList()
        if (inlineLeaks.isNotEmpty()) {
            warnings += "Inline scaffold vocabulary detected: ${inlineLeaks.joinToString(", ")}"
        }

        val vaultNumbersCorpus = buildString {
            sources.forEach { append(it.rawBody).append(' ').append(it.summary).append(' ') }
            quotes.forEach { append(it.quoteText).append(' ') }
            claims.forEach {
                append(it.claim).append(' ').append(it.quotedSupport).append(' ').append(it.numbersJson).append(' ')
            }
        }
        val orphanNumbers = REPORT_NUMBER_RE.findAll(maskedBody)
            .map { it.value }
            .distinct()
            .filter { num ->
                val bare = num.trimEnd('%')
                !vaultNumbersCorpus.contains(num) && !vaultNumbersCorpus.contains(bare)
            }
            .take(8)
            .toList()
        if (orphanNumbers.isNotEmpty()) {
            warnings += "Numeric consistency: figures not found directly in vault claims/sources: ${orphanNumbers.joinToString(", ")}"
        }

        return ShipGateResult(
            passed = failures.isEmpty(),
            wordCount = effectiveWords,
            citationCount = totalCitations,
            citationDensityPer1kWords = density,
            unresolvedCitations = unresolved,
            retractedCitations = retractedUnacknowledged,
            unverifiedQuotes = unverifiedQuotes,
            failures = failures,
            warnings = warnings
        )
    }

    private fun isRetractionAcknowledgedNearMarker(body: String, marker: String): Boolean {
        var idx = body.indexOf(marker)
        while (idx != -1) {
            val start = (idx - 200).coerceAtLeast(0)
            val end = (idx + marker.length + 200).coerceAtMost(body.length)
            if (body.substring(start, end).contains("retract", ignoreCase = true)) {
                return true
            }
            idx = body.indexOf(marker, idx + marker.length)
        }
        return false
    }
}
