package com.hyperresearch.android.security

/**
 * Exact Kotlin port of hyperresearch `core/patterns.py` and `core/note.py` wiki-link / code masking logic.
 *
 * Guarantees:
 * 1. Linear-time CommonMark fenced code block stripping (backticks & tildes, nested length matching)
 *    and linear-time inline backtick span stripping/masking so shell/bash `[[ -n "$k" ]]` or `arr[0]`
 *    inside code never become citations or broken wiki-links.
 * 2. Linear-time `WIKI_LINK_RE` excluding `[` inside brackets and rejecting `[[Label]](url)` markdown links.
 * 3. Full `isValidWikiLinkTarget()` filtering: URLs, anchors, paths, numeric/symbol/roman/prefix footnotes,
 *    figure/table/eq/algo doc cross-references, template placeholders `{...}`, shell fragments,
 *    unbalanced `[`/`]`, and path traversal (`..`, `.`).
 */
object WikiLinkParser {

    /**
     * Match `[[target]]` and `[[target|display]]`, excluding `[` inside the target/alias to avoid
     * quadratic backtracking and rejecting `[[Label]](url)` markdown links via `(?!\()`.
     */
    val WIKI_LINK_RE: Regex = Regex("""\[\[([^\]\[|]+)(?:\|[^\]\[]+)?\]\](?!\()""")

    private val BACKTICK_RUN_RE = Regex("""`+""")
    private val CITATION_FOOTNOTE_RE = Regex("""^\^?\d+(?:[\s,;\-]+\d+)*$""")
    private val CITE_PREFIX_RE = Regex("""^(?:cite|ref|note|fn|footnote|endnote)[\s_:-]*\d+$""", RegexOption.IGNORE_CASE)
    private val ROMAN_FOOTNOTE_RE = Regex(
        """^(?=[ivxlcdm])M{0,4}(?:CM|CD|D?C{0,3})(?:XC|XL|L?X{0,3})(?:IX|IV|V?I{0,3})$""",
        RegexOption.IGNORE_CASE
    )
    private val SYMBOL_FOOTNOTE_RE = Regex("""^[\*\u2020\u2021\u00a7\u00b6#\u25b3\u25bd]{1,3}$""")
    private val DOC_REF_PREFIX_RE = Regex(
        """^(?:fig(?:ure)?|tab(?:le)?|eq(?:uation)?|scheme|chart|plate|box|algo(?:rithm)?)[-_:]?[a-z]?\d\w*$""",
        RegexOption.IGNORE_CASE
    )
    private val TEMPLATE_PLACEHOLDER_RE = Regex("""\{[^{}]*\}""")
    private val SHELL_FRAGMENT_CHARS_RE = Regex("""[$"`=\\<>;]""")
    private val NON_NEWLINE_RE = Regex("""[^\n]""")

    /**
     * Linear-time CommonMark fenced code block stripper (`strip_fenced_blocks`).
     * Preserves line count so line offsets remain aligned.
     */
    fun stripFencedBlocks(text: String): String {
        val lines = text.split("\n")
        val runs = ArrayList<Pair<String, Int>>(lines.size)
        val closers = IntArray(lines.size)

        for (i in lines.indices) {
            val content = lines[i].trimStart(' ', '\t')
            val first = content.firstOrNull()
            val marker = if (first == '`' || first == '~') first.toString() else ""
            val run = if (marker.isNotEmpty()) {
                var count = 0
                while (count < content.length && content[count] == first) count++
                count
            } else 0
            runs.add(marker to run)
            closers[i] = if (run >= 3 && content.substring(run).trim(' ', '\t', '\r').isEmpty()) run else 0
        }

        val longestBacktickAfter = IntArray(lines.size)
        val longestTildeAfter = IntArray(lines.size)
        var bestBacktick = 0
        var bestTilde = 0
        for (i in lines.indices.reversed()) {
            longestBacktickAfter[i] = bestBacktick
            longestTildeAfter[i] = bestTilde
            val (marker, _) = runs[i]
            if (marker == "`") bestBacktick = maxOf(bestBacktick, closers[i])
            if (marker == "~") bestTilde = maxOf(bestTilde, closers[i])
        }

        val out = ArrayList<String>(lines.size)
        var fenceMarker = ""
        var fenceLen = 0
        for (i in lines.indices) {
            val line = lines[i]
            val (marker, run) = runs[i]
            if (fenceLen > 0) {
                if (marker == fenceMarker && closers[i] >= fenceLen) {
                    fenceLen = 0
                    fenceMarker = ""
                }
                out.add("")
            } else {
                val content = line.trimStart(' ', '\t')
                val validOpener = run >= 3 &&
                    (marker == "~" || (marker == "`" && !content.substring(run).contains('`'))) &&
                    ((marker == "`" && longestBacktickAfter[i] >= run) ||
                        (marker == "~" && longestTildeAfter[i] >= run))
                if (validOpener) {
                    fenceMarker = marker
                    fenceLen = run
                    out.add("")
                } else {
                    out.add(line)
                }
            }
        }
        return out.joinToString("\n")
    }

    /**
     * Linear-time CommonMark inline backtick code span stripper/masker (`_strip_inline_code`).
     * When [keepLength] is true, replaces non-newline chars inside matched code spans with spaces,
     * preserving exact character offsets on every line.
     */
    fun stripInlineCode(text: String, keepLength: Boolean = false): String {
        val runs = BACKTICK_RUN_RE.findAll(text).map { it.range.first to (it.range.last + 1) }.toList()
        if (runs.size < 2) return text

        val byLen = HashMap<Int, MutableList<Int>>()
        runs.forEachIndexed { idx, (a, b) ->
            byLen.getOrPut(b - a) { mutableListOf() }.add(idx)
        }
        val cursor = HashMap<Int, Int>(byLen.size)
        byLen.keys.forEach { cursor[it] = 0 }

        val out = StringBuilder(text.length)
        var pos = 0
        var i = 0
        while (i < runs.size) {
            val (a, b) = runs[i]
            val n = b - a
            val group = byLen[n] ?: emptyList()
            var k = cursor[n] ?: 0
            while (k < group.size && group[k] <= i) k++
            cursor[n] = k
            if (k == group.size) {
                i++
                continue
            }
            val j = group[k]
            val end = runs[j].second
            out.append(text, pos, a)
            if (keepLength) {
                out.append(NON_NEWLINE_RE.replace(text.substring(a, end), " "))
            } else {
                var newlines = 0
                for (cIdx in a until end) {
                    if (text[cIdx] == '\n') newlines++
                }
                if (newlines > 0) {
                    repeat(newlines) { out.append('\n') }
                } else {
                    out.append(' ')
                }
            }
            pos = end
            i = j + 1
        }
        out.append(text, pos, text.length)
        return out.toString()
    }

    fun stripCode(text: String): String = stripInlineCode(stripFencedBlocks(text), keepLength = false)

    fun maskCode(text: String): String = stripInlineCode(stripFencedBlocks(text), keepLength = true)

    fun isValidWikiLinkTarget(rawRef: String): Boolean {
        val ref = rawRef.trim()
        if (ref.isEmpty()) return false
        val lower = ref.lowercase()
        if (lower.startsWith("http://") ||
            lower.startsWith("https://") ||
            lower.startsWith("ftp://") ||
            lower.startsWith("mailto:") ||
            ref.startsWith("#") ||
            ref.startsWith("/")
        ) return false
        if (CITATION_FOOTNOTE_RE.matches(ref)) return false
        if (CITE_PREFIX_RE.matches(ref)) return false
        if (ROMAN_FOOTNOTE_RE.matches(ref)) return false
        if (SYMBOL_FOOTNOTE_RE.matches(ref)) return false
        if (TEMPLATE_PLACEHOLDER_RE.containsMatchIn(ref)) return false
        if (SHELL_FRAGMENT_CHARS_RE.containsMatchIn(ref)) return false
        if (ref.startsWith("-") || ref.startsWith("!")) return false
        if (ref.split("/").any { it == ".." || it == "." }) return false
        if (ref.count { it == '[' } != ref.count { it == ']' }) return false
        return !DOC_REF_PREFIX_RE.matches(ref)
    }

    /**
     * Extract all valid `[[target]]` note references from Markdown after stripping fenced & inline code.
     */
    fun extractValidWikiLinks(markdown: String, deduplicate: Boolean = true): List<String> {
        val stripped = stripCode(markdown)
        val targets = WIKI_LINK_RE.findAll(stripped)
            .map { it.groupValues[1].trim() }
            .filter { isValidWikiLinkTarget(it) }
        return if (deduplicate) targets.distinct().toList() else targets.toList()
    }
}
