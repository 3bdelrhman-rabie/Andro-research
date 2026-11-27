package com.hyperresearch.android.engine

import kotlinx.serialization.Serializable

enum class PipelineTier(val label: String, val steps: List<PipelineStep>) {
    LIGHT(
        label = "Light (5-Step)",
        steps = listOf(
            PipelineStep.STEP_1_DECOMPOSE,
            PipelineStep.STEP_2_WIDTH_SWEEP,
            PipelineStep.STEP_10_TRIPLE_DRAFT,
            PipelineStep.STEP_15_POLISH,
            PipelineStep.STEP_16_READABILITY_AUDIT
        )
    ),
    FULL(
        label = "Full (16-Step)",
        steps = listOf(
            PipelineStep.STEP_1_DECOMPOSE,
            PipelineStep.STEP_2_WIDTH_SWEEP,
            PipelineStep.STEP_3_CONTRADICTION_GRAPH,
            PipelineStep.STEP_4_LOCI_ANALYSIS,
            PipelineStep.STEP_5_DEPTH_INVESTIGATION,
            PipelineStep.STEP_6_CROSS_LOCUS_RECONCILE,
            PipelineStep.STEP_7_SOURCE_TENSIONS,
            PipelineStep.STEP_8_CORPUS_CRITIC,
            PipelineStep.STEP_9_EVIDENCE_DIGEST,
            PipelineStep.STEP_10_TRIPLE_DRAFT,
            PipelineStep.STEP_11_SYNTHESIZE,
            PipelineStep.STEP_12_CRITICS,
            PipelineStep.STEP_13_GAP_FETCH,
            PipelineStep.STEP_14_PATCHER,
            PipelineStep.STEP_14_5_CITE_CHECK,
            PipelineStep.STEP_15_POLISH,
            PipelineStep.STEP_16_READABILITY_AUDIT
        )
    )
}

enum class PipelineStage(val stageNumber: Int, val title: String) {
    STAGE_1_BREADTH(1, "Stage 1: Breadth Discovery"),
    STAGE_2_CONTRADICTION(2, "Stage 2: Contradiction & Corpus Critics"),
    STAGE_3_DEPTH(3, "Stage 3: Depth Investigation & Extraction"),
    STAGE_4_SYNTHESIS_SHIP(4, "Stage 4: Synthesis, Patch & Ship Gate")
}

enum class PipelineStep(
    val stepCode: String,
    val stepOrder: Int,
    val title: String,
    val stage: PipelineStage,
    val description: String
) {
    STEP_1_DECOMPOSE("1", 1, "Decompose & Classify", PipelineStage.STAGE_1_BREADTH, "Canonical query decomposition, modality classification, and tier gate."),
    STEP_2_WIDTH_SWEEP("2", 2, "Width Sweep", PipelineStage.STAGE_1_BREADTH, "Multi-query search across OpenAlex, Crossref, PubMed, ArXiv, and Web APIs."),
    STEP_3_CONTRADICTION_GRAPH("3", 3, "Contradiction Graph", PipelineStage.STAGE_2_CONTRADICTION, "Cluster opposing evidence across fetched sources into ranked fight clusters."),
    STEP_4_LOCI_ANALYSIS("4", 4, "Loci Analysis", PipelineStage.STAGE_3_DEPTH, "Partition investigation topics into dialectical loci with depth budgets."),
    STEP_5_DEPTH_INVESTIGATION("5", 5, "Depth Investigation", PipelineStage.STAGE_3_DEPTH, "Full-text HTML/PDF extraction wrapped in <untrusted-source> and position analysis."),
    STEP_6_CROSS_LOCUS_RECONCILE("6", 6, "Cross-Locus Reconcile", PipelineStage.STAGE_3_DEPTH, "Reconcile committed positions across loci into unified comparisons."),
    STEP_7_SOURCE_TENSIONS("7", 7, "Source Tensions", PipelineStage.STAGE_2_CONTRADICTION, "Isolate concrete expert disagreements and opposing evidence chains."),
    STEP_8_CORPUS_CRITIC("8", 8, "Corpus Critic", PipelineStage.STAGE_2_CONTRADICTION, "Ask what source would overturn the thesis and run targeted gap-fill queries."),
    STEP_9_EVIDENCE_DIGEST("9", 9, "Evidence Digest", PipelineStage.STAGE_3_DEPTH, "Extract verbatim quotes and high-quality empirical claims into the vault."),
    STEP_10_TRIPLE_DRAFT("10", 10, "Draft Ensemble", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Single draft (Light) or triple-angle parallel drafts (Full)."),
    STEP_11_SYNTHESIZE("11", 11, "Synthesize Report", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Merge ensemble drafts and explicit source tensions into cohesive final report."),
    STEP_12_CRITICS("12", 12, "Adversarial Critics", PipelineStage.STAGE_2_CONTRADICTION, "4-critic audit: Dialectic, Depth, Width, and Instruction compliance."),
    STEP_13_GAP_FETCH("13", 13, "Gap-Fetch", PipelineStage.STAGE_3_DEPTH, "Fetch missing citations and counter-evidence identified by Step 12 critics."),
    STEP_14_PATCHER("14", 14, "Surgical Patcher", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Apply surgical patch hunks only—never regenerate the whole report."),
    STEP_14_5_CITE_CHECK("14.5", 15, "Cite-Check", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Verify every [N] and [[note-id]] citation binding against vault sources."),
    STEP_15_POLISH("15", 16, "Polish & Hygiene", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Remove meta-filler and tighten prose via patch-only edits."),
    STEP_16_READABILITY_AUDIT("16", 17, "Readability & Ship Gate", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Verify citation density, quote integrity, non-retraction, and ship report.")
}

enum class Modality(val cliName: String) {
    COLLECT("collect"),
    SYNTHESIZE("synthesize"),
    COMPARE("compare"),
    FORECAST("forecast")
}

enum class SourceTier(val key: String, val weight: Double) {
    GROUND_TRUTH("ground_truth", 1.0),
    INSTITUTIONAL("institutional", 0.85),
    PRACTITIONER("practitioner", 0.70),
    UNKNOWN("unknown", 0.60),
    COMMENTARY("commentary", 0.40);

    companion object {
        fun fromKey(key: String?): SourceTier {
            return entries.firstOrNull { it.key.equals(key?.trim(), ignoreCase = true) } ?: UNKNOWN
        }
    }
}

enum class CiteVerdict(val label: String) {
    AUTO_PASS("auto-pass"),
    NEEDS_LLM("needs-llm"),
    SUPPORTED("supported"),
    PARTIALLY_SUPPORTED("partially-supported"),
    UNSUPPORTED("unsupported"),
    WRONG_SOURCE("wrong-source"),
    UNRESOLVED("unresolved")
}

@Serializable
data class PatchHunk(
    val targetSubstring: String,
    val replacementSubstring: String,
    val rationale: String
)

@Serializable
data class CiteCheckFinding(
    val sentence: String,
    val citationMarker: String,
    val resolvedSourceId: String?,
    val verdict: CiteVerdict,
    val reason: String
)

@Serializable
data class ShipGateResult(
    val passed: Boolean,
    val wordCount: Int,
    val citationCount: Int,
    val citationDensityPer1kWords: Double,
    val unresolvedCitations: Int,
    val retractedCitations: Int,
    val unverifiedQuotes: Int,
    val failures: List<String>
)
