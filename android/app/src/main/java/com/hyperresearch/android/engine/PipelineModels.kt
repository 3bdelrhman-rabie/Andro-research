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
    STEP_1_DECOMPOSE("1", 1, "Decompose & Classify", PipelineStage.STAGE_1_BREADTH, "Canonical query decomposition, RunLevers posture, modality classification, and tier gate."),
    STEP_2_WIDTH_SWEEP("2", 2, "Width Sweep", PipelineStage.STAGE_1_BREADTH, "Multi-query search, phase-2 lead chasing, and 6-dim utility scoring across academic & web APIs."),
    STEP_3_CONTRADICTION_GRAPH("3", 3, "Contradiction Graph", PipelineStage.STAGE_2_CONTRADICTION, "Cluster opposing evidence with independence weighting into ranked fight clusters."),
    STEP_4_LOCI_ANALYSIS("4", 4, "Loci Analysis", PipelineStage.STAGE_3_DEPTH, "Partition topics into dialectical/convergent loci with 0-40 scoring and depth budget brackets."),
    STEP_5_DEPTH_INVESTIGATION("5", 5, "Depth Investigation", PipelineStage.STAGE_3_DEPTH, "SSRF-guarded HTML/PDF + OA full-text extraction wrapped in <untrusted-source>."),
    STEP_6_CROSS_LOCUS_RECONCILE("6", 6, "Cross-Locus Reconcile", PipelineStage.STAGE_3_DEPTH, "Reconcile committed positions across loci into unified comparisons."),
    STEP_7_SOURCE_TENSIONS("7", 7, "Source Tensions", PipelineStage.STAGE_2_CONTRADICTION, "Isolate concrete expert disagreements and opposing evidence chains."),
    STEP_8_CORPUS_CRITIC("8", 8, "Corpus Critic", PipelineStage.STAGE_2_CONTRADICTION, "Challenge consensus with independence auditing and targeted falsification searches."),
    STEP_9_EVIDENCE_DIGEST("9", 9, "Evidence Digest", PipelineStage.STAGE_3_DEPTH, "Extract verbatim quotes and structured ClaimEntity claims into the vault."),
    STEP_10_TRIPLE_DRAFT("10", 10, "Draft Ensemble", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Single draft (Light) or triple-angle parallel drafts (Full)."),
    STEP_11_SYNTHESIZE("11", 11, "Synthesize Report", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Two-pass synthesis merging drafts and explicit source tensions with word-ceiling check."),
    STEP_12_CRITICS("12", 12, "Adversarial Critics", PipelineStage.STAGE_2_CONTRADICTION, "4-critic audit: Dialectic, Depth, Width (bloat), and Instruction compliance."),
    STEP_13_GAP_FETCH("13", 13, "Gap-Fetch", PipelineStage.STAGE_3_DEPTH, "Fetch missing citations and counter-evidence identified by Step 12 critics."),
    STEP_14_PATCHER("14", 14, "Surgical Patcher", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Apply bounded surgical patch hunks (<=500 chars) only—never regenerate."),
    STEP_14_5_CITE_CHECK("14.5", 15, "Cite-Check", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Strict 2+-digit numeric claim matching, 6-word shingles, and deterministic LLM triage."),
    STEP_15_POLISH("15", 16, "Polish & Hygiene", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Strip inline scaffold leaks, merge adjacent brackets, and tighten readability."),
    STEP_16_READABILITY_AUDIT("16", 17, "Readability & Ship Gate", PipelineStage.STAGE_4_SYNTHESIS_SHIP, "Verify CJK/Latin effective length, citation density, quote integrity, and ship report.")
}

enum class Modality(val cliName: String) {
    COLLECT("collect"),
    SYNTHESIZE("synthesize"),
    COMPARE("compare"),
    FORECAST("forecast")
}

enum class ResponseFormat(val cliName: String, val wordRange: IntRange) {
    SHORT("short", 500..2000),
    STRUCTURED("structured", 2000..5000),
    ARGUMENTATIVE("argumentative", 5000..10000)
}

enum class CitationStyle(val cliName: String) {
    INLINE("inline"),
    WIKILINK("wikilink"),
    NONE("none")
}

enum class RegisterMode(val cliName: String, val directive: String) {
    ANALYZE(
        "analyze",
        "Take analytical positions when evidence settles a mechanism; distinguish contested vs. settled claims cleanly."
    ),
    TEACH(
        "teach",
        "Explain mechanisms from first principles with brief plain-language definitions and even-handed treatment."
    ),
    SURVEY(
        "survey",
        "Map the full landscape equitably across schools and positions without forcing a single verdict."
    ),
    ADVOCATE(
        "advocate",
        "Argue a clear thesis supported by steel-manned opposing views and quantitative thresholds."
    )
}

enum class InferenceDepth(val cliName: String, val directive: String) {
    SURFACE("surface", "Stick strictly to explicit source statements without extrapolating unstated implications."),
    STANDARD("standard", "Synthesize cross-source implications grounded directly in verified claims and numbers."),
    DEEP("deep", "Surface latent systemic mechanisms, second-order interactions, and conditional scope boundaries.")
}

/**
 * Kotlin port of hyperresearch `core/levers.py`:
 * Run directives selected in Step 1 and injected into downstream pipeline roles.
 */
@Serializable
data class RunLevers(
    val register: RegisterMode = RegisterMode.ANALYZE,
    val inferenceDepth: InferenceDepth = InferenceDepth.STANDARD,
    val domainNotes: String = ""
) {
    fun composeShim(role: String): String = buildString {
        appendLine("## Run Directives (Binding for $role)")
        appendLine("- Register: ${register.cliName} — ${register.directive}")
        appendLine("- Inference depth: ${inferenceDepth.cliName} — ${inferenceDepth.directive}")
        if (domainNotes.isNotBlank()) {
            appendLine("- Domain notes: $domainNotes")
        }
    }.trim()
}

@Serializable
data class PromptDecomposition(
    val canonicalQuery: String,
    val pipelineTier: PipelineTier = PipelineTier.FULL,
    val responseFormat: ResponseFormat = ResponseFormat.STRUCTURED,
    val citationStyle: CitationStyle = CitationStyle.INLINE,
    val requiredSectionHeadings: List<String> = emptyList(),
    val entities: List<String> = emptyList(),
    val subQuestions: List<String> = emptyList(),
    val levers: RunLevers = RunLevers()
)

enum class LocusFlavor {
    CONVERGENT,
    DIALECTICAL
}

/**
 * 4-dimension Locus priority scoring (0..40) and profile depth brackets from `core/profiles.py`:
 * `(30 -> 15 sources, 20 -> 10 sources, 10 -> 5 sources, 0 -> 3 sources)`
 */
@Serializable
data class ScoredLocus(
    val topic: String,
    val flavor: LocusFlavor = LocusFlavor.DIALECTICAL,
    val centrality: Int = 6,     // 0..10
    val contention: Int = 6,     // 0..10
    val uncertainty: Int = 6,    // 0..10
    val queryWeight: Int = 7     // 0..10
) {
    val compositeScore: Int get() = (centrality + contention + uncertainty + queryWeight).coerceIn(0, 40)

    fun allocatedSourceBudget(): Int = when {
        compositeScore >= 30 -> 15
        compositeScore >= 20 -> 10
        compositeScore >= 10 -> 5
        else -> 3
    }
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

enum class CriticFailureMode(val cliName: String) {
    MISSING("missing"),
    UNDER_COVERED("under-covered"),
    WRONG_ORDER("wrong-order"),
    WRONG_FORMAT("wrong-format"),
    VAGUE_RECOMMENDATION("vague-recommendation"),
    DECOMPOSITION_GAP("decomposition-gap"),
    BLOAT("bloat"),
    COUNTER_EVIDENCE_OMITTED("counter-evidence-omitted")
}

@Serializable
data class CriticFinding(
    val criticType: String, // dialectic | depth | width | instruction
    val severity: String,   // critical | major | minor
    val location: String,
    val issue: String,
    val evidence: String = "",
    val recommendation: String,
    val failureMode: String = ""
)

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
    val reason: String,
    val isStrongNumeric: Boolean = false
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
    val failures: List<String>,
    val warnings: List<String> = emptyList()
)
