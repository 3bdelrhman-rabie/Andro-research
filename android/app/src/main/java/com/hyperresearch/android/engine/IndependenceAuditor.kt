package com.hyperresearch.android.engine

import com.hyperresearch.android.data.local.SourceEntity
import java.net.URI
import java.net.URLDecoder
import java.nio.charset.StandardCharsets

data class IndependenceCluster(
    val rootSourceId: String,
    val memberIds: List<String>,
    val independenceWeight: Double,
    val matchReason: String
)

data class IndependenceAuditResult(
    val weightsBySourceId: Map<String, Double>,
    val clusters: List<IndependenceCluster>
) {
    fun effectiveCount(sourceIds: Collection<String>): Double =
        sourceIds.distinct().sumOf { weightsBySourceId[it] ?: 1.0 }
}

/**
 * Exact Kotlin port of `core/independence.py` + `core/similarity.py`:
 * Detects canonical-URL duplicates, wire-service syndication copies (`WIRE_MARKERS`),
 * and near-duplicate body text (`word shingles n=3`, `Jaccard >= 0.7`),
 * assigning root = earliest fetched = 1.0 and cluster members = 1.0 / cluster.size.
 */
object IndependenceAuditor {
    const val BODY_SIMILARITY_THRESHOLD = 0.7
    private const val WIRE_SCAN_CHARS = 1500
    private const val WIRE_PREFIX_TOKENS = 10

    private val TRACKING_PARAMS = setOf(
        "fbclid", "gclid", "mc_cid", "mc_eid", "ref", "source", "_hsenc", "_hsmi", "igshid"
    )

    private val WIRE_MARKERS = listOf(
        "associated press",
        "business wire",
        "prnewswire",
        "pr newswire",
        "globenewswire",
        "accesswire",
        "(reuters)",
        "(ap)",
        "afp"
    )

    private val WHITESPACE_AND_PUNCT = Regex("""[\p{Punct}]+""")

    fun canonicalUrl(url: String): String {
        val trimmed = url.trim()
        if (trimmed.isEmpty()) return ""
        return try {
            val uri = URI(trimmed)
            val scheme = if (uri.scheme.isNullOrBlank()) "https" else "https"
            var host = (uri.host ?: "").lowercase()
            if (host.startsWith("www.")) host = host.removePrefix("www.")
            val path = (uri.path ?: "").trimEnd('/').ifEmpty { "" }
            val query = uri.rawQuery
                ?.split("&")
                ?.mapNotNull { part ->
                    val eq = part.indexOf('=')
                    val rawKey = if (eq >= 0) part.substring(0, eq) else part
                    val rawVal = if (eq >= 0) part.substring(eq + 1) else ""
                    val key = URLDecoder.decode(rawKey, StandardCharsets.UTF_8)
                    val lowerKey = key.lowercase()
                    if (lowerKey.isEmpty() || lowerKey.startsWith("utm_") || lowerKey in TRACKING_PARAMS) {
                        null
                    } else {
                        val valDec = URLDecoder.decode(rawVal, StandardCharsets.UTF_8)
                        key to valDec
                    }
                }
                ?.sortedWith(compareBy({ it.first }, { it.second }))
                ?.joinToString("&") { (k, v) -> if (v.isEmpty()) k else "$k=$v" }
                .orEmpty()

            if (host.isEmpty()) trimmed.lowercase() else buildString {
                append(scheme).append("://").append(host)
                if (uri.port != -1 && uri.port != 80 && uri.port != 443) {
                    append(":").append(uri.port)
                }
                append(path)
                if (query.isNotEmpty()) append("?").append(query)
            }
        } catch (_: Exception) {
            trimmed.lowercase().trimEnd('/')
        }
    }

    fun tokenize(text: String): List<String> =
        text.lowercase()
            .replace(WHITESPACE_AND_PUNCT, " ")
            .trim()
            .split(Regex("""\s+"""))
            .filter { it.isNotEmpty() }

    fun wordShingles(text: String, n: Int = 3): Set<String> {
        val tokens = tokenize(text)
        if (tokens.isEmpty()) return emptySet()
        if (tokens.size < n) return setOf(tokens.joinToString(" "))
        val result = HashSet<String>(tokens.size - n + 1)
        for (i in 0..(tokens.size - n)) {
            result.add(tokens.subList(i, i + n).joinToString(" "))
        }
        return result
    }

    fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() && b.isEmpty()) return 1.0
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val (small, large) = if (a.size <= b.size) a to b else b to a
        var inter = 0
        for (item in small) {
            if (item in large) inter++
        }
        val union = a.size + b.size - inter
        return if (union == 0) 0.0 else inter.toDouble() / union.toDouble()
    }

    fun wireSignature(body: String): String? {
        if (body.isBlank()) return null
        val head = body.take(WIRE_SCAN_CHARS).lowercase()
        val marker = WIRE_MARKERS.firstOrNull { head.contains(it) } ?: return null
        val tokens = tokenize(head).filter { it.length >= 4 }.take(WIRE_PREFIX_TOKENS)
        if (tokens.size < 4) return null
        return "$marker|${tokens.joinToString(" ")}"
    }

    fun audit(sources: List<SourceEntity>): IndependenceAuditResult {
        if (sources.isEmpty()) return IndependenceAuditResult(emptyMap(), emptyList())

        val n = sources.size
        val parent = IntArray(n) { it }
        val reasons = HashMap<Int, String>()

        fun find(x: Int): Int {
            var cur = x
            while (parent[cur] != cur) {
                parent[cur] = parent[parent[cur]]
                cur = parent[cur]
            }
            return cur
        }

        fun union(a: Int, b: Int, reason: String) {
            val ra = find(a)
            val rb = find(b)
            if (ra != rb) {
                val (root, child) = if (sources[ra].fetchedAtEpochMs <= sources[rb].fetchedAtEpochMs) ra to rb else rb to ra
                parent[child] = root
                reasons.putIfAbsent(root, reason)
            }
        }

        // 1. Canonical URL collisions
        val byCanon = HashMap<String, Int>()
        sources.forEachIndexed { idx, src ->
            val canon = canonicalUrl(src.url)
            if (canon.isNotEmpty()) {
                val prev = byCanon.putIfAbsent(canon, idx)
                if (prev != null) union(prev, idx, "canonical-url")
            }
        }

        // 2. Wire-service syndication markers
        val byWire = HashMap<String, Int>()
        sources.forEachIndexed { idx, src ->
            val text = src.rawBody.ifBlank { src.summary }
            val sig = wireSignature(text)
            if (sig != null) {
                val prev = byWire.putIfAbsent(sig, idx)
                if (prev != null) union(prev, idx, "wire-syndication")
            }
        }

        // 3. Body word-shingle near-duplicates (jaccard >= 0.7)
        val shingles = sources.map { src ->
            val text = src.rawBody.ifBlank { src.summary }
            if (text.length >= 160) wordShingles(text, 3) else emptySet()
        }
        for (i in 0 until n) {
            if (shingles[i].size < 12) continue
            for (j in (i + 1) until n) {
                if (shingles[j].size < 12) continue
                if (find(i) == find(j)) continue
                if (jaccard(shingles[i], shingles[j]) >= BODY_SIMILARITY_THRESHOLD) {
                    union(i, j, "near-duplicate-body")
                }
            }
        }

        val groups = HashMap<Int, MutableList<Int>>()
        for (i in 0 until n) {
            groups.getOrPut(find(i)) { mutableListOf() }.add(i)
        }

        val weights = HashMap<String, Double>(n)
        val clusters = mutableListOf<IndependenceCluster>()
        for ((rootIdx, memberIndices) in groups) {
            val size = memberIndices.size
            val weight = if (size <= 1) 1.0 else (1.0 / size)
            val orderedMembers = memberIndices.sortedBy { sources[it].fetchedAtEpochMs }
            val earliestIdx = orderedMembers.first()
            orderedMembers.forEach { mIdx ->
                val src = sources[mIdx]
                weights[src.id] = if (size > 1 && mIdx == earliestIdx) 1.0 else weight
            }
            if (size > 1) {
                clusters.add(
                    IndependenceCluster(
                        rootSourceId = sources[earliestIdx].id,
                        memberIds = orderedMembers.map { sources[it].id },
                        independenceWeight = weight,
                        matchReason = reasons[rootIdx] ?: "clustered"
                    )
                )
            }
        }

        return IndependenceAuditResult(weightsBySourceId = weights, clusters = clusters)
    }
}
