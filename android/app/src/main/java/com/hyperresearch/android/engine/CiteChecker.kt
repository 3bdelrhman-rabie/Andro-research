package com.hyperresearch.android.engine

import com.hyperresearch.android.data.local.ClaimEntity
import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.security.WikiLinkParser
import kotlin.math.floor

/**
 * Exact Kotlin port of `hyperresearch/core/citecheck.py`:
 * 1. Masks code spans/fences via `WikiLinkParser.maskCode()` before scanning markers so `arr[0]` or bash code is ignored.
 * 2. Splits sentences with CJK + Latin boundary support (`(?<=[.!?。！？])\s*(?=[A-Z\u4e00-\u9fff])|\n+`).
 * 3. Resolves `[N]` (including grouped `[7, 12]`, ignoring `[0]`/`[007]` unless defined) and `[[note-id]]`.
 * 4. Triage rules (#150):
 *    - Numbers with >=2 digits require matching inside a single ClaimEntity or ExtractedQuoteEntity
 *      (either exact normalized match or all 2+-digit figures + a 6-word sequential shingle in the SAME record).
 *    - Non-numeric claims pass only via 6-consecutive-word sequential normalized shingle overlap.
 * 5. Deterministic `sampleNeedsLlm(findings, sampleRate = 0.6)` sends 100% of strong numeric pairs plus
 *    evenly strided weak pairs via `floor(seen * rate)` without randomness.
 */
object CiteChecker {
    private val SOURCES_HEADER_RE = Regex("""^##\s+(Sources|References)\b""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val SOURCES_ENTRY_RE = Regex("""^\s*\[(\d{1,3})]\s+(.+)$""")
    private val URL_RE = Regex("""https?://\S+""")
    private val NUMBERED_CITE_RE = Regex("""\[(\d{1,3}(?:\s*,\s*\d{1,3})*)]""")
    private val SENTENCE_SPLIT_RE = Regex("""(?<=[.!?])\s+(?=[A-Z\u4e00-\u9fff])|(?<=[。！？])\s*|\n+""")
    private val NUMBER_RE = Regex("""\d[\d,]*\.?\d*%?""")
    private val LINK_DEF_RE = Regex("""^\s*\[\d+]:""")
    private val STRONG_MARKERS = listOf("%", "$", "billion", "million", "increase", "decrease", "grew", "fell")

    fun parseSourcesMapping(
        reportText: String,
        sources: List<SourceEntity>
    ): Map<String, SourceEntity?> {
        val mapping = mutableMapOf<String, SourceEntity?>()
        var inSources = false
        for (line in reportText.lines()) {
            if (Regex("""^##\s+(Sources|References)\b""", RegexOption.IGNORE_CASE).containsMatchIn(line)) {
                inSources = true
                continue
            }
            if (inSources && line.startsWith("## ")) break
            if (!inSources) continue

            val match = SOURCES_ENTRY_RE.find(line) ?: continue
            val num = match.groupValues[1]
            val rest = match.groupValues[2]
            val url = URL_RE.find(rest)?.value?.trimEnd('.', ',', ')')
            val canonicalUrl = url?.let { IndependenceAuditor.canonicalUrl(it) }
            val doi = url?.let { SourceDeduplicator.normalizeDoi(extractDoi(it)) }

            val matched = when {
                url != null -> sources.firstOrNull { it.url == url }
                    ?: sources.firstOrNull { IndependenceAuditor.canonicalUrl(it.url) == canonicalUrl }
                    ?: sources.firstOrNull { doi != null && SourceDeduplicator.normalizeDoi(it.doi) == doi }
                else -> null
            } ?: sources.firstOrNull { src ->
                val titlePrefix = rest.substringBefore("http").trim(' ', '.', '-', '–')
                titlePrefix.isNotBlank() && src.title.equals(titlePrefix, ignoreCase = true)
            }

            mapping[num] = matched
        }
        return mapping
    }

    fun verifyCitations(
        reportText: String,
        sources: List<SourceEntity>,
        quotes: List<ExtractedQuoteEntity>,
        claims: List<ClaimEntity> = emptyList()
    ): List<CiteCheckFinding> {
        val numberedMap = parseSourcesMapping(reportText, sources)
        val sourceById = sources.associateBy { it.id }
        val quotesBySource = quotes.groupBy { it.sourceId }
        val claimsBySource = claims.groupBy { it.sourceId }

        val body = reportText.split(SOURCES_HEADER_RE, limit = 2).firstOrNull().orEmpty()
        val maskedBody = WikiLinkParser.maskCode(body)
        val findings = mutableListOf<CiteCheckFinding>()

        val rawLines = body.split("\n")
        val maskedLines = maskedBody.split("\n")

        for (i in rawLines.indices) {
            val rawLine = rawLines[i]
            val maskedLine = maskedLines.getOrElse(i) { "" }
            if (maskedLine.isBlank() || LINK_DEF_RE.containsMatchIn(rawLine)) continue

            val spans = sentenceSpans(rawLine)
            for ((start, end) in spans) {
                val sentence = rawLine.substring(start, end).trim()
                val maskedSentence = maskedLine.substring(start.coerceAtMost(maskedLine.length), end.coerceAtMost(maskedLine.length)).trim()
                if (sentence.isBlank() || sentence.startsWith("#")) continue

                for (m in NUMBERED_CITE_RE.findAll(maskedSentence)) {
                    val nums = m.groupValues[1].split(Regex("""\s*,\s*"""))
                    if (nums.any { it.startsWith("0") && !numberedMap.containsKey(it) }) continue

                    for (n in nums) {
                        if (!numberedMap.containsKey(n)) {
                            if (numberedMap.isNotEmpty()) {
                                findings += CiteCheckFinding(
                                    sentence = sentence,
                                    citationMarker = "[$n]",
                                    resolvedSourceId = null,
                                    verdict = CiteVerdict.UNRESOLVED,
                                    reason = "no-sources-entry",
                                    isStrongNumeric = isStrongSentence(sentence)
                                )
                            }
                        } else {
                            val source = numberedMap[n]
                            if (source == null) {
                                findings += CiteCheckFinding(
                                    sentence = sentence,
                                    citationMarker = "[$n]",
                                    resolvedSourceId = null,
                                    verdict = CiteVerdict.UNRESOLVED,
                                    reason = "unresolved-entry",
                                    isStrongNumeric = isStrongSentence(sentence)
                                )
                            } else {
                                findings += triageBinding(
                                    sentence = sentence,
                                    marker = "[$n]",
                                    source = source,
                                    sourceQuotes = quotesBySource[source.id].orEmpty(),
                                    sourceClaims = claimsBySource[source.id].orEmpty()
                                )
                            }
                        }
                    }
                }

                for (m in WikiLinkParser.WIKI_LINK_RE.findAll(maskedSentence)) {
                    val id = m.groupValues[1].trim()
                    if (!WikiLinkParser.isValidWikiLinkTarget(id)) continue
                    val source = sourceById[id]
                    if (source == null) {
                        findings += CiteCheckFinding(
                            sentence = sentence,
                            citationMarker = "[[$id]]",
                            resolvedSourceId = null,
                            verdict = CiteVerdict.UNRESOLVED,
                            reason = "unknown-note-id",
                            isStrongNumeric = isStrongSentence(sentence)
                        )
                    } else {
                        findings += triageBinding(
                            sentence = sentence,
                            marker = "[[$id]]",
                            source = source,
                            sourceQuotes = quotesBySource[source.id].orEmpty(),
                            sourceClaims = claimsBySource[source.id].orEmpty()
                        )
                    }
                }
            }
        }

        return findings
    }

    /**
     * Exact port of `sample_needs_llm`:
     * Sends 100% of `isStrongNumeric` (number/magnitude-bearing) `NEEDS_LLM` findings
     * plus a deterministic evenly-strided `sampleRate` fraction of remaining weak `NEEDS_LLM` findings.
     */
    fun sampleNeedsLlm(findings: List<CiteCheckFinding>, sampleRate: Double = 0.6): List<CiteCheckFinding> {
        val rate = sampleRate.coerceIn(0.0, 1.0)
        val out = mutableListOf<CiteCheckFinding>()
        var weakSeen = 0
        for (item in findings) {
            if (item.verdict != CiteVerdict.NEEDS_LLM) continue
            if (item.isStrongNumeric) {
                out += item
                continue
            }
            weakSeen++
            if (floor(weakSeen * rate).toInt() > floor((weakSeen - 1) * rate).toInt()) {
                out += item
            }
        }
        return out
    }

    private fun triageBinding(
        sentence: String,
        marker: String,
        source: SourceEntity,
        sourceQuotes: List<ExtractedQuoteEntity>,
        sourceClaims: List<ClaimEntity>
    ): CiteCheckFinding {
        val strong = isStrongSentence(sentence)
        if (source.isRetracted) {
            return CiteCheckFinding(
                sentence = sentence,
                citationMarker = marker,
                resolvedSourceId = source.id,
                verdict = CiteVerdict.UNSUPPORTED,
                reason = "Source is marked retracted",
                isStrongNumeric = strong
            )
        }

        val cleanedSentence = norm(
            WikiLinkParser.WIKI_LINK_RE.replace(NUMBERED_CITE_RE.replace(sentence, ""), "")
        ).trim(' ', '.', ',', ':', ';')

        // #150: Only 2+ digit figures count as numeric evidence ("Step 1" or "GPT-4" takes non-numeric path).
        val nums = NUMBER_RE.findAll(cleanedSentence)
            .map { it.value }
            .filter { it.replace(",", "").trimEnd('.').length >= 2 }
            .toList()

        val evidenceUnits: List<String> = buildList {
            sourceClaims.forEach {
                if (it.claim.isNotBlank()) add(norm(it.claim))
                if (it.quotedSupport.isNotBlank()) add(norm(it.quotedSupport))
            }
            sourceQuotes.forEach {
                if (it.quoteText.isNotBlank()) add(norm(it.quoteText))
            }
        }

        if (nums.isNotEmpty()) {
            val matched = evidenceUnits.any { unit ->
                val cleanUnit = unit.trim(' ', '.', ',', ':', ';')
                if (cleanedSentence == cleanUnit) {
                    true
                } else {
                    val allNumsInSameUnit = nums.all { n -> cleanUnit.contains(n) }
                    allNumsInSameUnit && hasSixWordShingle(cleanedSentence, cleanUnit)
                }
            }
            return if (matched) {
                CiteCheckFinding(sentence, marker, source.id, CiteVerdict.AUTO_PASS, "Numeric claim verified in single vault quote/claim", strong)
            } else {
                CiteCheckFinding(sentence, marker, source.id, CiteVerdict.NEEDS_LLM, "Numeric claim requires LLM semantic check", strong)
            }
        }

        val blob = norm(
            buildString {
                evidenceUnits.forEach { append(it).append(' ') }
                if (evidenceUnits.isEmpty()) {
                    append(source.summary).append(' ').append(source.rawBody)
                }
            }
        )
        val matched = hasSixWordShingle(cleanedSentence, blob)

        return if (matched) {
            CiteCheckFinding(sentence, marker, source.id, CiteVerdict.AUTO_PASS, "6-word sequential shingle verified", strong)
        } else {
            CiteCheckFinding(sentence, marker, source.id, CiteVerdict.NEEDS_LLM, "Requires semantic LLM entailment verification", strong)
        }
    }

    private fun hasSixWordShingle(sentenceNorm: String, corpusNorm: String): Boolean {
        val words = sentenceNorm.split(' ').filter { it.isNotEmpty() }
        if (words.size < 6) {
            return words.size >= 3 && corpusNorm.contains(words.joinToString(" "))
        }
        for (i in 0..(words.size - 6)) {
            val shingle = words.subList(i, i + 6).joinToString(" ")
            if (corpusNorm.contains(shingle)) return true
        }
        return false
    }

    private fun isStrongSentence(sentence: String): Boolean {
        val lower = sentence.lowercase()
        return STRONG_MARKERS.any { lower.contains(it) } || NUMBER_RE.containsMatchIn(sentence)
    }

    private fun sentenceSpans(line: String): List<Pair<Int, Int>> {
        val spans = mutableListOf<Pair<Int, Int>>()
        var pos = 0
        for (m in SENTENCE_SPLIT_RE.findAll(line)) {
            addTrimmedSpan(line, pos, m.range.first, spans)
            pos = m.range.last + 1
        }
        addTrimmedSpan(line, pos, line.length, spans)
        return spans
    }

    private fun addTrimmedSpan(text: String, start: Int, end: Int, out: MutableList<Pair<Int, Int>>) {
        var s = start
        var e = end
        while (s < e && text[s].isWhitespace()) s++
        while (e > s && text[e - 1].isWhitespace()) e--
        if (s < e) out.add(s to e)
    }

    private fun norm(text: String): String =
        text.lowercase().replace(Regex("""\s+"""), " ").trim()

    private fun extractDoi(url: String): String? =
        Regex("""10\.\d{4,9}/[-._;()/:A-Za-z0-9]+""").find(url)?.value
}
