package com.hyperresearch.android.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.outlined.Info
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.hyperresearch.android.data.local.ClaimEntity
import com.hyperresearch.android.data.local.ContradictionEntity
import com.hyperresearch.android.data.local.ExtractedQuoteEntity
import com.hyperresearch.android.data.local.FinalReportEntity
import com.hyperresearch.android.data.local.InvestigationEntity
import com.hyperresearch.android.data.local.SourceEntity
import com.hyperresearch.android.data.local.VaultNoteEntity
import com.hyperresearch.android.engine.HubRankResult
import com.hyperresearch.android.ui.VaultLintIssue
import com.hyperresearch.android.ui.theme.HyperresearchColors

@Composable
fun VaultExplorerScreen(
    investigations: List<InvestigationEntity>,
    selectedInvestigationId: String?,
    report: FinalReportEntity?,
    sources: List<SourceEntity>,
    claims: List<ClaimEntity>,
    quotes: List<ExtractedQuoteEntity>,
    contradictions: List<ContradictionEntity>,
    notes: List<VaultNoteEntity>,
    hubs: List<HubRankResult>,
    noteBacklinksMap: Map<String, List<String>>,
    lintIssues: List<VaultLintIssue>,
    onSelectInvestigation: (String) -> Unit,
    onExportMarkdown: () -> Unit
) {
    var activeTab by remember { mutableIntStateOf(0) }
    var showShipGateInfo by remember { mutableStateOf(false) }
    var expandedSourceId by remember { mutableStateOf<String?>(null) }
    var expandedNoteId by remember { mutableStateOf<String?>(null) }
    val sourceMap = remember(sources) { sources.associateBy { it.id } }
    val noteTitleMap = remember(notes) { notes.associate { it.id to it.title } }

    if (showShipGateInfo) {
        AlertDialog(
            onDismissRequest = { showShipGateInfo = false },
            containerColor = MaterialTheme.colorScheme.surface,
            title = { Text("Ship Gate Audit", maxLines = 1, overflow = TextOverflow.Ellipsis) },
            text = {
                Text(
                    "Ship Gate checks language-aware word bounds, citation density, zero unresolved [N]/[[wikilink]] markers, zero unacknowledged retracted citations, verbatim quote & numeric claim grounding, and scaffold leak checks.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            confirmButton = {
                TextButton(onClick = { showShipGateInfo = false }) {
                    Text("Close", maxLines = 1)
                }
            }
        )
    }

    Column(modifier = Modifier.fillMaxSize()) {
        if (investigations.isEmpty() && notes.isEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp),
                verticalArrangement = Arrangement.Center
            ) {
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "Vault Empty",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Run an investigation or create notes via MCP to explore reports, claims, backlinks, and lint.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
            return
        }

        val active = investigations.firstOrNull { it.id == selectedInvestigationId } ?: investigations.firstOrNull()

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = active?.vaultTag ?: "mcp-notes",
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    color = MaterialTheme.colorScheme.primary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = active?.query ?: "${notes.size} vault notes indexed",
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
            if (active != null) {
                Button(
                    onClick = onExportMarkdown,
                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp)
                ) {
                    Icon(Icons.Default.Download, contentDescription = null, modifier = Modifier.size(16.dp))
                    Spacer(Modifier.width(6.dp))
                    Text("Export MD", maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }

        ScrollableTabRow(
            selectedTabIndex = activeTab,
            edgePadding = 16.dp,
            containerColor = MaterialTheme.colorScheme.surface,
            contentColor = MaterialTheme.colorScheme.primary,
            divider = { HorizontalDivider(color = MaterialTheme.colorScheme.outline) }
        ) {
            Tab(
                selected = activeTab == 0,
                onClick = { activeTab = 0 },
                text = { Text("Report", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            Tab(
                selected = activeTab == 1,
                onClick = { activeTab = 1 },
                text = { Text("Claims (${claims.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            Tab(
                selected = activeTab == 2,
                onClick = { activeTab = 2 },
                text = { Text("Quotes (${quotes.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            Tab(
                selected = activeTab == 3,
                onClick = { activeTab = 3 },
                text = { Text("Tensions (${contradictions.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            Tab(
                selected = activeTab == 4,
                onClick = { activeTab = 4 },
                text = { Text("Sources (${sources.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            Tab(
                selected = activeTab == 5,
                onClick = { activeTab = 5 },
                text = { Text("Notes (${notes.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
            Tab(
                selected = activeTab == 6,
                onClick = { activeTab = 6 },
                text = { Text("Graph (${lintIssues.size})", maxLines = 1, overflow = TextOverflow.Ellipsis) }
            )
        }

        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            when (activeTab) {
                0 -> {
                    item {
                        if (report != null) {
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Gate: ${if (report.shipGatePassed) "PASS" else "WARN"} · ${report.wordCount}w · ${"%.1f".format(report.citationDensityPer1k)}/1k",
                                            style = MaterialTheme.typography.labelMedium,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (report.shipGatePassed) HyperresearchColors.SuccessGreen else MaterialTheme.colorScheme.error,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        IconButton(onClick = { showShipGateInfo = true }, modifier = Modifier.size(32.dp)) {
                                            Icon(
                                                imageVector = Icons.Outlined.Info,
                                                contentDescription = "Ship Gate info",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant
                                            )
                                        }
                                    }
                                    if (report.shipGateNotes.isNotBlank()) {
                                        Text(
                                            text = report.shipGateNotes,
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                    Text(report.markdownContent, style = MaterialTheme.typography.bodyMedium)
                                }
                            }
                        } else {
                            Text(
                                text = if (active != null) "Report synthesis in progress." else "No investigations run yet; browse Notes or Graph tabs.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    items(investigations, key = { it.id }) { inv ->
                        val isSelected = active?.id == inv.id
                        Card(
                            onClick = { onSelectInvestigation(inv.id) },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(
                                width = 1.dp,
                                color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline
                            )
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = inv.vaultTag,
                                    style = MaterialTheme.typography.labelMedium,
                                    fontFamily = FontFamily.Monospace,
                                    color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = inv.query,
                                    style = MaterialTheme.typography.bodySmall,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }
                    }
                }

                1 -> {
                    if (claims.isEmpty()) {
                        item {
                            EmptyTabHint("No extracted claims stored for this investigation.")
                        }
                    } else {
                        items(claims, key = { it.id }) { claim ->
                            val stanceColor = when (claim.stance.lowercase()) {
                                "supports" -> HyperresearchColors.SuccessGreen
                                "refutes" -> MaterialTheme.colorScheme.error
                                "mixed" -> HyperresearchColors.WarningAmber
                                else -> MaterialTheme.colorScheme.primary
                            }
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${claim.stance.uppercase()} · ${claim.confidence.uppercase()}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = stanceColor,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = if (claim.verifiedInSource) "VERIFIED" else "UNVERIFIED",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (claim.verifiedInSource) HyperresearchColors.SuccessGreen else HyperresearchColors.WarningAmber,
                                            maxLines = 1
                                        )
                                    }
                                    Text(claim.claim, style = MaterialTheme.typography.bodyMedium)
                                    if (claim.quotedSupport.isNotBlank()) {
                                        Text(
                                            text = "\"${claim.quotedSupport}\"",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 4,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    val numbersPreview = claim.numbersJson.takeIf { it != "[]" && it.isNotBlank() }
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = sourceMap[claim.sourceId]?.title ?: claim.sourceId,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.secondary,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        if (numbersPreview != null) {
                                            Text(
                                                text = numbersPreview,
                                                style = MaterialTheme.typography.labelSmall,
                                                fontFamily = FontFamily.Monospace,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                    if (claim.scopeConditions.isNotBlank()) {
                                        Text(
                                            text = "Scope: ${claim.scopeConditions}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 2,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                2 -> {
                    items(quotes, key = { it.id }) { quote ->
                        val src = sourceMap[quote.sourceId]
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = if (quote.verifiedInSource) "Verified Quote" else "Quote",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = quote.sourceId,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                                Text("\"${quote.quoteText}\"", style = MaterialTheme.typography.bodyMedium)
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                Text(
                                    text = src?.title ?: quote.claimContext,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                src?.url?.takeIf { it.isNotBlank() }?.let { sourceUrl ->
                                    Text(
                                        text = sourceUrl,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                src?.doi?.takeIf { it.isNotBlank() }?.let { doi ->
                                    Text(
                                        text = "DOI: $doi",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                3 -> {
                    items(contradictions, key = { it.id }) { item ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = item.topicLocus,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = item.severity,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = HyperresearchColors.WarningAmber,
                                        maxLines = 1
                                    )
                                }
                                Text(
                                    text = "For (${item.proponentSourceId}): ${item.proponentClaim}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                Text(
                                    text = "Against (${item.opponentSourceId}): ${item.opponentClaim}",
                                    style = MaterialTheme.typography.bodySmall
                                )
                                HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                Text(
                                    text = item.tensionSummary,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                    }
                }

                4 -> {
                    items(sources, key = { it.id }) { src ->
                        val isExpanded = expandedSourceId == src.id
                        Card(
                            onClick = { expandedSourceId = if (isExpanded) null else src.id },
                            modifier = Modifier.fillMaxWidth(),
                            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                        ) {
                            Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${src.provider.uppercase()} · ${src.sourceTier}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (src.isRetracted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = if (src.isRetracted) "RETRACTED" else "Q ${"%.2f".format(src.qualityScore)}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = if (src.isRetracted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1
                                    )
                                }
                                Text(
                                    text = src.title,
                                    style = MaterialTheme.typography.bodyMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = if (isExpanded) 5 else 2,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = src.url,
                                    style = MaterialTheme.typography.labelSmall,
                                    fontFamily = FontFamily.Monospace,
                                    color = MaterialTheme.colorScheme.secondary,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                if (src.oaRecoveryKind != null || src.independenceScore < 0.99) {
                                    val badges = buildList {
                                        src.oaRecoveryKind?.let { kind ->
                                            val oaProvider = src.oaSource?.let { ":$it" }.orEmpty()
                                            add("OA ${kind.uppercase()}$oaProvider")
                                        }
                                        if (src.independenceScore < 0.99) {
                                            add("Indep ${"%.2f".format(src.independenceScore)}")
                                        }
                                    }.joinToString(" · ")
                                    Text(
                                        text = badges,
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = HyperresearchColors.WarningAmber,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                if (src.summary.isNotBlank()) {
                                    Text(
                                        text = src.summary,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = if (isExpanded) 12 else 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }

                5 -> {
                    if (notes.isEmpty()) {
                        item {
                            EmptyTabHint("No VaultNoteEntity notes saved yet.")
                        }
                    } else {
                        items(notes, key = { it.id }) { note ->
                            val isExpanded = expandedNoteId == note.id
                            val backlinks = noteBacklinksMap[note.id].orEmpty()
                            Card(
                                onClick = { expandedNoteId = if (isExpanded) null else note.id },
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "${note.noteType.uppercase()} · ${note.status}",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (note.isRetracted) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "${note.wordCount}w · ${backlinks.size} links",
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1
                                        )
                                    }
                                    Text(
                                        text = note.title.ifBlank { note.id },
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = if (isExpanded) 4 else 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Text(
                                        text = "id: ${note.id}${note.parent.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""}",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.secondary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    if (note.tagsCsv.isNotBlank()) {
                                        Text(
                                            text = "Tags: ${note.tagsCsv}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    if (isExpanded) {
                                        if (backlinks.isNotEmpty()) {
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                            Text(
                                                text = "Backlinks (${backlinks.size}): " + backlinks.joinToString(", ") { srcId ->
                                                    noteTitleMap[srcId]?.take(28) ?: srcId
                                                },
                                                style = MaterialTheme.typography.labelSmall,
                                                color = MaterialTheme.colorScheme.primary,
                                                maxLines = 3,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        if (note.body.isNotBlank()) {
                                            HorizontalDivider(color = MaterialTheme.colorScheme.outline)
                                            Text(
                                                text = note.body,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 18,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }

                else -> {
                    item {
                        SectionHeading("PageRank Hubs (${hubs.size})")
                    }
                    if (hubs.isEmpty()) {
                        item {
                            EmptyTabHint("No cross-note [[wikilink]] hubs formed yet.")
                        }
                    } else {
                        items(hubs.take(12), key = { "hub-${it.noteId}" }) { hub ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(12.dp),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = hub.title.ifBlank { hub.noteId },
                                            style = MaterialTheme.typography.bodyMedium,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = hub.noteId,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.secondary,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = "PR ${"%.3f".format(hub.rank)} · ${hub.inboundLinks} in",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontFamily = FontFamily.Monospace,
                                        color = MaterialTheme.colorScheme.primary,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }

                    item {
                        SectionHeading("Vault Lint (${lintIssues.size})")
                    }
                    if (lintIssues.isEmpty()) {
                        item {
                            EmptyTabHint("All vault health checks passed.")
                        }
                    } else {
                        items(lintIssues.take(60)) { issue ->
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
                            ) {
                                Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = issue.rule,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = if (issue.severity == "warning") HyperresearchColors.WarningAmber else MaterialTheme.colorScheme.primary,
                                            modifier = Modifier.weight(1f),
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = issue.noteId,
                                            style = MaterialTheme.typography.labelSmall,
                                            fontFamily = FontFamily.Monospace,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = issue.message,
                                        style = MaterialTheme.typography.bodySmall,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SectionHeading(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        color = MaterialTheme.colorScheme.primary,
        maxLines = 1,
        overflow = TextOverflow.Ellipsis
    )
}

@Composable
private fun EmptyTabHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 2,
        overflow = TextOverflow.Ellipsis
    )
}
