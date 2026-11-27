package com.hyperresearch.android.engine

import kotlin.math.abs

data class CandidateWork(
    val id: String,
    val title: String,
    val url: String,
    val doi: String? = null,
    val year: Int? = null,
    val authors: String = "",
    val venue: String = "",
    val abstractText: String = "",
    val citationCount: Int? = null,
    val provider: String,
    val sourceTier: SourceTier = SourceTier.UNKNOWN,
    val isRetracted: Boolean = false,
    val oaUrl: String? = null
)

/**
 * Cross-provider deduplicator matching hyperresearch/scholar/dedup.py:
 * 1. Exact normalized DOI match
 * 2. Normalized title key + year within +/- 1
 * Keeps the record with richer metadata (abstract length + citation count + OA URL).
 */
object SourceDeduplicator {
    private val NON_ALNUM = Regex("""[^a-z0-9]+""")

    fun normalizeDoi(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        val cleaned = raw.trim()
            .removePrefix("https://doi.org/")
            .removePrefix("http://doi.org/")
            .removePrefix("doi:")
            .trim()
            .lowercase()
        return cleaned.ifBlank { null }
    }

    fun normalizeTitleKey(title: String): String {
        return NON_ALNUM.replace(title.lowercase(), " ").trim().replace(Regex("""\s+"""), " ")
    }

    fun deduplicate(candidates: List<CandidateWork>): List<CandidateWork> {
        val accepted = mutableListOf<CandidateWork>()
        val byDoi = mutableMapOf<String, Int>()
        val byTitle = mutableMapOf<String, MutableList<Int>>()

        for (work in candidates) {
            val doi = normalizeDoi(work.doi)
            val titleKey = normalizeTitleKey(work.title)
            if (titleKey.isBlank() && doi == null) continue

            val existingIdx = when {
                doi != null && byDoi.containsKey(doi) -> byDoi[doi]
                titleKey.isNotBlank() -> byTitle[titleKey]?.firstOrNull { idx ->
                    val prevYear = accepted[idx].year
                    val currYear = work.year
                    prevYear == null || currYear == null || abs(prevYear - currYear) <= 1
                }
                else -> null
            }

            if (existingIdx != null) {
                val merged = mergeWorks(accepted[existingIdx], work)
                accepted[existingIdx] = merged
            } else {
                val newIdx = accepted.size
                accepted.add(work.copy(doi = doi ?: work.doi))
                if (doi != null) byDoi[doi] = newIdx
                if (titleKey.isNotBlank()) {
                    byTitle.getOrPut(titleKey) { mutableListOf() }.add(newIdx)
                }
            }
        }
        return accepted
    }

    private fun mergeWorks(a: CandidateWork, b: CandidateWork): CandidateWork {
        val aScore = richnessScore(a)
        val bScore = richnessScore(b)
        val primary = if (aScore >= bScore) a else b
        val secondary = if (aScore >= bScore) b else a

        return primary.copy(
            doi = primary.doi ?: secondary.doi,
            year = primary.year ?: secondary.year,
            authors = primary.authors.ifBlank { secondary.authors },
            venue = primary.venue.ifBlank { secondary.venue },
            abstractText = if (primary.abstractText.length >= secondary.abstractText.length) {
                primary.abstractText
            } else {
                secondary.abstractText
            },
            citationCount = maxOfNullable(primary.citationCount, secondary.citationCount),
            isRetracted = primary.isRetracted || secondary.isRetracted,
            oaUrl = primary.oaUrl ?: secondary.oaUrl
        )
    }

    private fun richnessScore(w: CandidateWork): Int {
        var score = 0
        if (!w.doi.isNullOrBlank()) score += 3
        if (w.abstractText.isNotBlank()) score += 2
        if (!w.oaUrl.isNullOrBlank()) score += 2
        if ((w.citationCount ?: 0) > 0) score += 1
        return score
    }

    private fun maxOfNullable(a: Int?, b: Int?): Int? = when {
        a == null -> b
        b == null -> a
        else -> maxOf(a, b)
    }
}
