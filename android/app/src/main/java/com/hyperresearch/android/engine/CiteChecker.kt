package com.hyperresearch.android.engine

import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.SourceEntity

/**
 * Kotlin port of hyperresearch/core/citecheck.py:
 * 1. Parses ## Sources / ## References entries to map [N] -> SourceEntity.
 * 2. Extracts (sentence, citationMarker) bindings for [N] and [[source-id]].
 * 3. Runs mechanical triage (numeric match against verified quotes vs word overlap)
 *    before marking ambiguous claims as NEEDS_LLM for LLM verification.
 */
object CiteChecker {
    private val SOURCES_HEADER_RE = Regex("""^##\s+(Sources|References)\b""", setOf(RegexOption.IGNORE_CASE, RegexOption.MULTILINE))
    private val SOURCES_ENTRY_RE = Regex("""^\s*\[(\d{1,3})]\s+(.+)$""")
    private val URL_RE = Regex("""https?://\S+""")
    private val NUMBERED_CITE_RE = Regex("""\[(\d{1,3}(?:\s*,\s*\d{1,3})*)]""")
    private val WIKI_LINK_RE = Regex("""\[\[([a-zA-Z0-9._-]+)(?:\|[^]]+)?]]""")
    private val SENTENCE_SPLIT_RE = Regex("""(?<=[.!?])\s+(?=[A-Z])|\n+""")
    private val NUMBER_RE = Regex("""\d[\d,]*\.?\d*%?""")
    private val WORD_RE = Regex("""[a-z0-9]{4,}""")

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
            val doi = url?.let { SourceDeduplicator.normalizeDoi(extractDoi(it)) }

            val matched = when {
                url != null -> sources.firstOrNull { it.url == url }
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
        quotes: List<ExtractedQuoteEntity>
    ): List<CiteCheckFinding> {
        val numberedMap = parseSourcesMapping(reportText, sources)
        val sourceById = sources.associateBy { it.id }
        val quotesBySource = quotes.groupBy { it.sourceId }

        val body = reportText.split(SOURCES_HEADER_RE, limit = 2).firstOrNull().orEmpty()
        val findings = mutableListOf<CiteCheckFinding>()

        val sentences = body.split(SENTENCE_SPLIT_RE)
            .map { it.trim() }
            .filter { it.isNotBlank() && !it.startsWith("#") && !Regex("""^\s*\[\d+]:""").containsMatchIn(it) }

        for (sentence in sentences) {
            for (m in NUMBERED_CITE_RE.findAll(sentence)) {
                val nums = m.groupValues[1].split(Regex("""\s*,\s*"""))
                if (nums.any { it.startsWith("0") && !numberedMap.containsKey(it) }) continue

                for (n in nums) {
                    if (!numberedMap.containsKey(n)) {
                        findings += CiteCheckFinding(
                            sentence = sentence,
                            citationMarker = "[$n]",
                            resolvedSourceId = null,
                            verdict = CiteVerdict.UNRESOLVED,
                            reason = "no-sources-entry"
                        )
                    } else {
                        val source = numberedMap[n]
                        if (source == null) {
                            findings += CiteCheckFinding(
                                sentence = sentence,
                                citationMarker = "[$n]",
                                resolvedSourceId = null,
                                verdict = CiteVerdict.UNRESOLVED,
                                reason = "unresolved-entry"
                            )
                        } else {
                            findings += triageBinding(sentence, "[$n]", source, quotesBySource[source.id].orEmpty())
                        }
                    }
                }
            }

            for (m in WIKI_LINK_RE.findAll(sentence)) {
                val id = m.groupValues[1]
                val source = sourceById[id]
                if (source == null) {
                    findings += CiteCheckFinding(
                        sentence = sentence,
                        citationMarker = "[[$id]]",
                        resolvedSourceId = null,
                        verdict = CiteVerdict.UNRESOLVED,
                        reason = "unknown-note-id"
                    )
                } else {
                    findings += triageBinding(sentence, "[[$id]]", source, quotesBySource[source.id].orEmpty())
                }
            }
        }

        return findings
    }

    private fun triageBinding(
        sentence: String,
        marker: String,
        source: SourceEntity,
        sourceQuotes: List<ExtractedQuoteEntity>
    ): CiteCheckFinding {
        if (source.isRetracted) {
            return CiteCheckFinding(
                sentence = sentence,
                citationMarker = marker,
                resolvedSourceId = source.id,
                verdict = CiteVerdict.UNSUPPORTED,
                reason = "Source is marked retracted"
            )
        }

        val sentenceNumbers = NUMBER_RE.findAll(sentence).map { it.value }.toSet()
        val corpusText = buildString {
            append(source.title).append(' ')
            append(source.summary).append(' ')
            append(source.rawBody).append(' ')
            sourceQuotes.forEach { append(it.quoteText).append(' ') }
        }

        if (sentenceNumbers.isNotEmpty()) {
            val allNumbersPresent = sentenceNumbers.all { num -> corpusText.contains(num) }
            return if (allNumbersPresent) {
                CiteCheckFinding(sentence, marker, source.id, CiteVerdict.AUTO_PASS, "Numeric figures matched in vault source")
            } else {
                CiteCheckFinding(sentence, marker, source.id, CiteVerdict.NEEDS_LLM, "Numeric claim requires LLM semantic check")
            }
        }

        val sentenceWords = WORD_RE.findAll(sentence.lowercase()).map { it.value }.toSet()
        val sourceWords = WORD_RE.findAll(corpusText.lowercase()).map { it.value }.toSet()
        val overlap = sentenceWords.intersect(sourceWords).size
        val ratio = if (sentenceWords.isEmpty()) 0.0 else overlap.toDouble() / sentenceWords.size

        return if (ratio >= 0.45 && overlap >= 4) {
            CiteCheckFinding(sentence, marker, source.id, CiteVerdict.AUTO_PASS, "Lexical overlap ($overlap tokens) verified")
        } else {
            CiteCheckFinding(sentence, marker, source.id, CiteVerdict.NEEDS_LLM, "Requires semantic LLM entailment verification")
        }
    }

    private fun extractDoi(url: String): String? {
        val m = Regex("""10\.\d{4,9}/[-._;()/:A-Za-z0-9]+""").find(url)
        return m?.value
    }
}
