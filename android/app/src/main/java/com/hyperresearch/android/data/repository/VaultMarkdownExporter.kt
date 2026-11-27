package com.hyperresearch.android.data.repository

import android.content.Context
import com.hyperresearch.android.data.local.ContradictionEntity
import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.FinalReportEntity
import com.hyperresearch.android.data.local.InvestigationEntity
import com.hyperresearch.android.data.local.SourceEntity
import java.io.File
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/**
 * Exports any Room-backed investigation into structured Markdown (.md)
 * with YAML frontmatter matching the hyperresearch vault note layout.
 */
object VaultMarkdownExporter {
    fun buildMarkdownBundle(
        investigation: InvestigationEntity,
        report: FinalReportEntity?,
        sources: List<SourceEntity>,
        quotes: List<ExtractedQuoteEntity>,
        contradictions: List<ContradictionEntity>
    ): String {
        val createdIso = DateTimeFormatter.ISO_INSTANT.format(
            Instant.ofEpochMilli(investigation.createdAtEpochMs).atOffset(ZoneOffset.UTC)
        )

        return buildString {
            appendLine("---")
            appendLine("id: ${investigation.id}")
            appendLine("vault_tag: ${investigation.vaultTag}")
            appendLine("tier: ${investigation.tier}")
            appendLine("modality: ${investigation.modality}")
            appendLine("status: ${investigation.status}")
            appendLine("created: $createdIso")
            appendLine("source_count: ${sources.size}")
            appendLine("contradiction_count: ${contradictions.size}")
            appendLine("ship_gate_passed: ${report?.shipGatePassed ?: false}")
            appendLine("---")
            appendLine()
            appendLine("# ${report?.title ?: investigation.query}")
            appendLine()
            appendLine("> Canonical Query: ${investigation.query}")
            appendLine()
            if (report != null) {
                appendLine(report.markdownContent.trim())
                appendLine()
            } else {
                appendLine("_Final report pending synthesis._")
                appendLine()
            }

            if (contradictions.isNotEmpty()) {
                appendLine("## Detected Contradictions")
                appendLine()
                contradictions.forEachIndexed { idx, item ->
                    appendLine("${idx + 1}. **${item.topicLocus}** (${item.severity}, ${item.resolvedStatus})")
                    appendLine("   - Proponent (`${item.proponentSourceId}`): ${item.proponentClaim}")
                    appendLine("   - Opponent (`${item.opponentSourceId}`): ${item.opponentClaim}")
                    appendLine("   - Tension: ${item.tensionSummary}")
                }
                appendLine()
            }

            if (quotes.isNotEmpty()) {
                appendLine("## Verified Evidence Quotes")
                appendLine()
                quotes.forEach { quote ->
                    appendLine("- \"${quote.quoteText}\" — `${quote.sourceId}` (${quote.claimContext})")
                }
                appendLine()
            }

            if (sources.isNotEmpty() && !(report?.markdownContent?.contains("## Sources") ?: false)) {
                appendLine("## Sources")
                appendLine()
                sources.forEachIndexed { index, src ->
                    val doiPart = src.doi?.let { " DOI: $it." } ?: ""
                    val qPart = " (Quality: ${"%.2f".format(src.qualityScore)})"
                    appendLine("[${index + 1}] ${src.title}. ${src.url}$doiPart$qPart")
                }
            }
        }
    }

    fun writeToVaultExportDir(
        context: Context,
        investigation: InvestigationEntity,
        markdown: String
    ): File {
        val dir = File(context.getExternalFilesDir(null) ?: context.filesDir, "vault_exports")
        if (!dir.exists()) dir.mkdirs()
        val safeTag = investigation.vaultTag.replace(Regex("""[^A-Za-z0-9_.-]"""), "_")
        val file = File(dir, "final_report_$safeTag.md")
        file.writeText(markdown, Charsets.UTF_8)
        return file
    }
}
