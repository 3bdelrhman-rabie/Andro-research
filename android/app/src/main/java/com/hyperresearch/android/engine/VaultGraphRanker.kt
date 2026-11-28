package com.hyperresearch.android.engine

import com.hyperresearch.android.data.local.VaultNoteEntity
import com.hyperresearch.android.security.WikiLinkParser
import kotlin.math.abs

data class HubRankResult(
    val noteId: String,
    val title: String,
    val rank: Double,
    val inboundLinks: Int
)

/**
 * Kotlin port of hyperresearch `core/graphrank.py`:
 * Iterative PageRank over the resolved vault link graph (damping = 0.85, maxIter = 50,
 * convergence = 1e-6, stub notes excluded, normalized so max rank = 1.0).
 */
object VaultGraphRanker {
    const val DAMPING = 0.85
    const val MAX_ITERATIONS = 50
    const val CONVERGENCE = 1e-6

    fun computeCentrality(
        nodes: Collection<String>,
        edges: List<Pair<String, String>>,
        damping: Double = DAMPING,
        maxIterations: Int = MAX_ITERATIONS
    ): Map<String, Double> {
        val nodeList = nodes.distinct().sorted()
        val n = nodeList.size
        if (n == 0) return emptyMap()

        val nodeSet = nodeList.toHashSet()
        val outLinks = HashMap<String, MutableList<String>>(n)
        val inLinks = HashMap<String, MutableList<String>>(n)
        nodeList.forEach {
            outLinks[it] = mutableListOf()
            inLinks[it] = mutableListOf()
        }

        for ((src, dst) in edges) {
            if (src != dst && src in nodeSet && dst in nodeSet) {
                outLinks[src]!!.add(dst)
                inLinks[dst]!!.add(src)
            }
        }

        val initial = 1.0 / n
        var scores = HashMap<String, Double>(n).apply {
            nodeList.forEach { put(it, initial) }
        }
        val base = (1.0 - damping) / n

        for (iter in 0 until maxIterations) {
            val danglingSum = nodeList
                .filter { outLinks[it]!!.isEmpty() }
                .sumOf { scores[it] ?: 0.0 }
            val danglingContrib = damping * danglingSum / n

            val newScores = HashMap<String, Double>(n)
            var diff = 0.0
            for (node in nodeList) {
                val inbound = inLinks[node]!!
                var rankSum = 0.0
                for (src in inbound) {
                    val outDeg = outLinks[src]!!.size
                    if (outDeg > 0) {
                        rankSum += (scores[src] ?: 0.0) / outDeg
                    }
                }
                val newVal = base + danglingContrib + damping * rankSum
                newScores[node] = newVal
                diff += abs(newVal - (scores[node] ?: 0.0))
            }
            scores = newScores
            if (diff < CONVERGENCE) break
        }

        val maxScore = scores.values.maxOrNull() ?: 0.0
        if (maxScore > 0.0) {
            return scores.mapValues { (_, v) ->
                (v / maxScore).let { kotlin.math.round(it * 1_000_000.0) / 1_000_000.0 }
            }
        }
        return scores
    }

    /**
     * Build graph edges directly from VaultNoteEntity bodies + valid `[[wikilinks]]`,
     * excluding stub notes (`Stub for [[...`) exactly like `core/graphrank.py`,
     * and return ranked hubs sorted descending.
     */
    fun rankVaultNotes(notes: List<VaultNoteEntity>): List<HubRankResult> {
        val realNotes = notes.filterNot { it.body.trimStart().startsWith("Stub for [[") }
        if (realNotes.isEmpty()) return emptyList()

        val idById = realNotes.associateBy { it.id }
        val idByTitleLower = HashMap<String, String>()
        realNotes.forEach { note ->
            val key = note.title.trim().lowercase()
            if (key.isNotEmpty() && !idByTitleLower.containsKey(key)) {
                idByTitleLower[key] = note.id
            }
        }

        val edges = mutableListOf<Pair<String, String>>()
        val inboundCount = HashMap<String, Int>(realNotes.size)
        realNotes.forEach { inboundCount[it.id] = 0 }

        for (note in realNotes) {
            val refs = WikiLinkParser.extractValidWikiLinks(note.body, deduplicate = true)
            for (ref in refs) {
                val targetId = when {
                    idById.containsKey(ref) -> ref
                    else -> idByTitleLower[ref.lowercase()]
                }
                if (targetId != null && targetId != note.id) {
                    edges.add(note.id to targetId)
                    inboundCount[targetId] = (inboundCount[targetId] ?: 0) + 1
                }
            }
        }

        val ranks = computeCentrality(realNotes.map { it.id }, edges)
        return realNotes.map { note ->
            HubRankResult(
                noteId = note.id,
                title = note.title,
                rank = ranks[note.id] ?: 0.0,
                inboundLinks = inboundCount[note.id] ?: 0
            )
        }.sortedWith(
            compareByDescending<HubRankResult> { it.rank }
                .thenByDescending { it.inboundLinks }
                .thenBy { it.noteId }
        )
    }
}
