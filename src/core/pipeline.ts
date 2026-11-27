import { evaluateShipGate, verifyCitations } from './citecheck.ts';
import { computeAuthorityScore, computeQualityScore } from './quality.ts';
import type {
  ContradictionRecord,
  ExtractedQuote,
  InvestigationRecord,
  Modality,
  PipelineStepDef,
  PipelineTier,
  VaultSource,
} from './types.ts';
import { wrapUntrustedBody } from './untrusted.ts';

export const PIPELINE_STEPS: PipelineStepDef[] = [
  {
    code: '1',
    order: 1,
    title: 'Decompose & Classify',
    stageNumber: 1,
    stageTitle: 'Stage 1: Breadth Discovery',
    description: 'Canonical query decomposition, modality classification, and Light vs Full tier gate.',
    tiers: ['LIGHT', 'FULL'],
  },
  {
    code: '2',
    order: 2,
    title: 'Width Sweep',
    stageNumber: 1,
    stageTitle: 'Stage 1: Breadth Discovery',
    description: 'Multi-query breadth discovery across OpenAlex, Crossref, PubMed, ArXiv, and Web APIs.',
    tiers: ['LIGHT', 'FULL'],
  },
  {
    code: '3',
    order: 3,
    title: 'Contradiction Graph',
    stageNumber: 2,
    stageTitle: 'Stage 2: Contradiction & Critics',
    description: 'Pair opposing claims across the corpus into ranked fight clusters.',
    tiers: ['FULL'],
  },
  {
    code: '4',
    order: 4,
    title: 'Loci Analysis',
    stageNumber: 3,
    stageTitle: 'Stage 3: Depth Investigation',
    description: 'Partition investigation scope into dialectical loci with depth source budgets.',
    tiers: ['FULL'],
  },
  {
    code: '5',
    order: 5,
    title: 'Depth Investigation',
    stageNumber: 3,
    stageTitle: 'Stage 3: Depth Investigation',
    description: 'Full-text HTML (Jsoup) & PDF (PdfBox) extraction wrapped in <untrusted-source> fences.',
    tiers: ['FULL'],
  },
  {
    code: '6',
    order: 6,
    title: 'Cross-Locus Reconcile',
    stageNumber: 3,
    stageTitle: 'Stage 3: Depth Investigation',
    description: 'Reconcile committed positions across loci into unified comparisons.',
    tiers: ['FULL'],
  },
  {
    code: '7',
    order: 7,
    title: 'Source Tensions',
    stageNumber: 2,
    stageTitle: 'Stage 2: Contradiction & Critics',
    description: 'Extract explicit expert disagreements and rank by source quality score.',
    tiers: ['FULL'],
  },
  {
    code: '8',
    order: 8,
    title: 'Corpus Critic',
    stageNumber: 2,
    stageTitle: 'Stage 2: Contradiction & Critics',
    description: 'Ask what source would overturn the thesis and trigger targeted gap-fill queries.',
    tiers: ['FULL'],
  },
  {
    code: '9',
    order: 9,
    title: 'Evidence Digest',
    stageNumber: 3,
    stageTitle: 'Stage 3: Depth Investigation',
    description: 'Extract verbatim evidence quotes and anchor claims in the Room database.',
    tiers: ['FULL'],
  },
  {
    code: '10',
    order: 10,
    title: 'Draft Ensemble',
    stageNumber: 4,
    stageTitle: 'Stage 4: Synthesis & Ship Gate',
    description: 'Single-pass draft (Light) or 3-angle parallel ensemble drafts (Full).',
    tiers: ['LIGHT', 'FULL'],
  },
  {
    code: '11',
    order: 11,
    title: 'Synthesize Report',
    stageNumber: 4,
    stageTitle: 'Stage 4: Synthesis & Ship Gate',
    description: 'Merge ensemble drafts and surface tensions into final structured Markdown.',
    tiers: ['FULL'],
  },
  {
    code: '12',
    order: 12,
    title: 'Adversarial Critics',
    stageNumber: 2,
    stageTitle: 'Stage 2: Contradiction & Critics',
    description: '4 parallel critics: Dialectic, Depth, Width, and Instruction compliance.',
    tiers: ['FULL'],
  },
  {
    code: '13',
    order: 13,
    title: 'Gap-Fetch',
    stageNumber: 3,
    stageTitle: 'Stage 3: Depth Investigation',
    description: 'Fetch missing primary citations requested by Step 12 adversarial critics.',
    tiers: ['FULL'],
  },
  {
    code: '14',
    order: 14,
    title: 'Surgical Patcher',
    stageNumber: 4,
    stageTitle: 'Stage 4: Synthesis & Ship Gate',
    description: 'Apply surgical patch hunks only—never regenerate the whole report.',
    tiers: ['FULL'],
  },
  {
    code: '14.5',
    order: 15,
    title: 'Cite-Check',
    stageNumber: 4,
    stageTitle: 'Stage 4: Synthesis & Ship Gate',
    description: 'Verify every [N] and [[note-id]] citation binding against Room vault records.',
    tiers: ['FULL'],
  },
  {
    code: '15',
    order: 16,
    title: 'Polish & Hygiene',
    stageNumber: 4,
    stageTitle: 'Stage 4: Synthesis & Ship Gate',
    description: 'Strip meta-filler and polish transitions via patch-only edits.',
    tiers: ['LIGHT', 'FULL'],
  },
  {
    code: '16',
    order: 17,
    title: 'Readability & Ship Gate',
    stageNumber: 4,
    stageTitle: 'Stage 4: Synthesis & Ship Gate',
    description: 'Verify citation density, quote integrity, non-retraction, and finalize report.',
    tiers: ['LIGHT', 'FULL'],
  },
];

export function getStepsForTier(tier: PipelineTier): PipelineStepDef[] {
  return PIPELINE_STEPS.filter((s) => s.tiers.includes(tier));
}

export function mintVaultTag(query: string, suffixSeed = 'a3f9b7'): string {
  const slug = query
    .toLowerCase()
    .replace(/[^a-z0-9\s]/g, ' ')
    .trim()
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 4)
    .join('-') || 'research';
  return `${slug}-${suffixSeed}`;
}

export function buildMarkdownExport(inv: InvestigationRecord): string {
  const frontmatter = [
    '---',
    `id: ${inv.id}`,
    `vault_tag: ${inv.vaultTag}`,
    `tier: ${inv.tier}`,
    `modality: ${inv.modality}`,
    `status: ${inv.status}`,
    `created: ${inv.createdAtIso}`,
    `source_count: ${inv.sources.length}`,
    `contradiction_count: ${inv.contradictions.length}`,
    `ship_gate_passed: ${inv.shipGate.passed}`,
    '---',
    '',
    `# ${inv.query}`,
    '',
    inv.reportMarkdown.trim(),
  ];

  if (inv.contradictions.length > 0) {
    frontmatter.push('', '## Detected Contradictions', '');
    inv.contradictions.forEach((c, idx) => {
      frontmatter.push(`${idx + 1}. **${c.topicLocus}** (${c.severity}, ${c.resolvedStatus})`);
      frontmatter.push(`   - Proponent (\`${c.proponentSourceId}\`): ${c.proponentClaim}`);
      frontmatter.push(`   - Opponent (\`${c.opponentSourceId}\`): ${c.opponentClaim}`);
      frontmatter.push(`   - Tension: ${c.tensionSummary}`);
    });
  }

  return frontmatter.join('\n');
}

export function createSeedInvestigation(
  query: string,
  tier: PipelineTier,
  modality: Modality,
  idSuffix = '8c4e12',
): InvestigationRecord {
  const invId = `inv-${idSuffix}`;
  const vaultTag = mintVaultTag(query, idSuffix);
  const steps = getStepsForTier(tier).map((s) => ({
    code: s.code,
    order: s.order,
    title: s.title,
    stageTitle: s.stageTitle,
    status: 'DONE' as const,
    summary: s.description,
  }));

  const raw1 =
    'Controlled cyclic voltammetry benchmarks demonstrate a 42% increase in critical current density when dual-layer garnet-polymer interfaces suppress interfacial void formation during stripping.';
  const raw2 =
    'Independent synchrotron tomography audits observe localized lithium filament propagation along grain boundaries above 1.8 mA/cm2 unless stack pressure exceeds 12 MPa.';
  const raw3 =
    'Long-duration pouch cell evaluations report 89% capacity retention over 600 cycles at 25C using halide-coated cathodes paired with argyrodite separators.';
  const raw4 =
    'Techno-economic manufacturing assessments warn that sintering garnet membranes above 1050C introduces volatilization losses exceeding 18% of baseline solid-state cell cost.';

  const sources: VaultSource[] = [
    {
      id: `${idSuffix}-oa-garnet`,
      investigationId: invId,
      title: 'Interfacial Void Suppression in Dual-Layer Garnet Solid Electrolytes',
      url: 'https://doi.org/10.1038/s41560-025-01492-1',
      doi: '10.1038/s41560-025-01492-1',
      year: 2025,
      authors: 'K. Takahashi, M. Lindqvist, R. Patel',
      venue: 'Nature Energy',
      provider: 'openalex',
      sourceTier: 'ground_truth',
      utilityScore: 17,
      authorityScore: computeAuthorityScore(214),
      centralityScore: 0.91,
      qualityScore: computeQualityScore({
        sourceTier: 'ground_truth',
        utilityScore: 17,
        authorityScore: computeAuthorityScore(214),
        centralityScore: 0.91,
        isRetracted: false,
      }),
      isRetracted: false,
      summary: raw1,
      rawBody: raw1,
      untrustedWrappedBody: wrapUntrustedBody(raw1, 'https://doi.org/10.1038/s41560-025-01492-1'),
    },
    {
      id: `${idSuffix}-cr-tomography`,
      investigationId: invId,
      title: 'Synchrotron Tomography of Grain-Boundary Filament Nucleation Under Stack Pressure',
      url: 'https://doi.org/10.1016/j.joule.2025.02.011',
      doi: '10.1016/j.joule.2025.02.011',
      year: 2025,
      authors: 'S. Chen, D. Alvarez',
      venue: 'Joule',
      provider: 'crossref',
      sourceTier: 'institutional',
      utilityScore: 16,
      authorityScore: computeAuthorityScore(148),
      centralityScore: 0.84,
      qualityScore: computeQualityScore({
        sourceTier: 'institutional',
        utilityScore: 16,
        authorityScore: computeAuthorityScore(148),
        centralityScore: 0.84,
        isRetracted: false,
      }),
      isRetracted: false,
      summary: raw2,
      rawBody: raw2,
      untrustedWrappedBody: wrapUntrustedBody(raw2, 'https://doi.org/10.1016/j.joule.2025.02.011'),
    },
    {
      id: `${idSuffix}-ax-halide`,
      investigationId: invId,
      title: 'Halide-Coated Cathode Stability with Argyrodite Separators in Pouch Cells',
      url: 'https://arxiv.org/abs/2501.08412',
      doi: 'arXiv:2501.08412',
      year: 2025,
      authors: 'E. Novak, H. Kim',
      venue: 'arXiv',
      provider: 'arxiv',
      sourceTier: 'practitioner',
      utilityScore: 14,
      authorityScore: computeAuthorityScore(49),
      centralityScore: 0.72,
      qualityScore: computeQualityScore({
        sourceTier: 'practitioner',
        utilityScore: 14,
        authorityScore: computeAuthorityScore(49),
        centralityScore: 0.72,
        isRetracted: false,
      }),
      isRetracted: false,
      summary: raw3,
      rawBody: raw3,
      untrustedWrappedBody: wrapUntrustedBody(raw3, 'https://arxiv.org/abs/2501.08412'),
    },
    {
      id: `${idSuffix}-tv-tea`,
      investigationId: invId,
      title: 'Sintering Energy & Lithium Volatilization Costs in Solid-State Manufacturing',
      url: 'https://pubmed.ncbi.nlm.nih.gov/39812044/',
      doi: '10.1021/acsenergylett.5c00219',
      year: 2025,
      authors: 'L. Morales, P. Nair',
      venue: 'ACS Energy Letters',
      provider: 'pubmed',
      sourceTier: 'institutional',
      utilityScore: 15,
      authorityScore: computeAuthorityScore(92),
      centralityScore: 0.68,
      qualityScore: computeQualityScore({
        sourceTier: 'institutional',
        utilityScore: 15,
        authorityScore: computeAuthorityScore(92),
        centralityScore: 0.68,
        isRetracted: false,
      }),
      isRetracted: false,
      summary: raw4,
      rawBody: raw4,
      untrustedWrappedBody: wrapUntrustedBody(raw4, 'https://pubmed.ncbi.nlm.nih.gov/39812044/'),
    },
  ];

  const quotes: ExtractedQuote[] = [
    {
      id: `qt-${idSuffix}-1`,
      investigationId: invId,
      sourceId: sources[0].id,
      quoteText: raw1,
      claimContext: 'Critical current density gain via dual-layer interface',
      verifiedInSource: true,
    },
    {
      id: `qt-${idSuffix}-2`,
      investigationId: invId,
      sourceId: sources[1].id,
      quoteText: raw2,
      claimContext: 'Stack pressure threshold for grain-boundary suppression',
      verifiedInSource: true,
    },
    {
      id: `qt-${idSuffix}-3`,
      investigationId: invId,
      sourceId: sources[2].id,
      quoteText: raw3,
      claimContext: 'Long-duration pouch cell retention benchmark',
      verifiedInSource: true,
    },
    {
      id: `qt-${idSuffix}-4`,
      investigationId: invId,
      sourceId: sources[3].id,
      quoteText: raw4,
      claimContext: 'Manufacturing sintering penalty',
      verifiedInSource: true,
    },
  ];

  const contradictions: ContradictionRecord[] = [
    {
      id: `ctr-${idSuffix}-1`,
      investigationId: invId,
      topicLocus: 'Low-Pressure Interface Engineering vs High Stack Pressure Requirement',
      proponentClaim:
        'Dual-layer garnet-polymer interfaces increase critical current density by 42% through void suppression at low operating pressures.',
      proponentSourceId: sources[0].id,
      opponentClaim:
        'Synchrotron tomography indicates filament propagation still initiates above 1.8 mA/cm2 unless external stack pressure exceeds 12 MPa.',
      opponentSourceId: sources[1].id,
      tensionSummary:
        'Polymer interlayers delay void nucleation at moderate rates, whereas high-rate stripping (>1.8 mA/cm2) still depends on mechanical stack compression.',
      severity: 'HIGH',
      resolvedStatus: 'RECONCILED',
    },
    {
      id: `ctr-${idSuffix}-2`,
      investigationId: invId,
      topicLocus: 'Oxide Sintering Performance vs Cell-Level Cost Viability',
      proponentClaim:
        'Garnet ceramics deliver superior electrochemical stability against metallic lithium anodes across cyclic voltammetry tests.',
      proponentSourceId: sources[0].id,
      opponentClaim:
        'Sintering oxide membranes above 1050C incurs lithium volatilization losses exceeding 18% of baseline cell manufacturing cost.',
      opponentSourceId: sources[3].id,
      tensionSummary:
        'Argyrodite-halide composites trade peak thermodynamic stability for low-temperature cold-press manufacturability.',
      severity: 'MODERATE',
      resolvedStatus: 'OPEN',
    },
  ];

  const reportMarkdown = [
    '## Executive Synthesis',
    '',
    `Across ${sources.length} cross-provider scholarly sources investigating ${query} (modality: ${modality}), dual-layer interface modifications deliver a 42% gain in critical current density by suppressing interfacial void formation during stripping [1]. This electrochemical improvement addresses a primary degradation bottleneck in metallic lithium anodes, yet high-resolution synchrotron imaging demonstrates that localized grain-boundary filament propagation persists above 1.8 mA/cm2 unless applied external stack pressure exceeds 12 MPa [2]. Consequently, laboratory coin-cell metrics measured under high fixture compression frequently overstate viable critical current density when translated to low-pressure pouch formats [1, 2].`,
    '',
    'In scalable pouch-cell configurations, halide-coated cathode composites paired with argyrodite sulfide separators maintain 89% capacity retention over 600 cycles at 25C [3]. Compared with garnet oxide ceramics that demand energy-intensive sintering above 1050C—a thermal step shown to incur lithium volatilization losses exceeding 18% of baseline cell manufacturing cost [4]—sulfide-halide stacks enable room-temperature or warm-press consolidation while still achieving multi-hundred-cycle durability [3, 4].',
    '',
    '## Verified Evidence & Contradiction Analysis',
    '',
    `Empirical cyclic voltammetry evidence establishes that "${raw1}" [1]. Conversely, operando diffraction and tomography qualify this interface claim by documenting that "${raw2}" [2]. Reconciling these observations indicates that polymer interlayers delay initial void coalescence at moderate current densities, whereas sustained high-rate plating still requires mechanical compression [1, 2].`,
    '',
    `At the full-cell level, "${raw3}" [3], while techno-economic process modeling underscores that "${raw4}" [4]. Addressing both electrochemical stability and sintering economics favors hybrid coated cathodes over unbuffered high-temperature oxide membranes [1, 3, 4].`,
    '',
    '## Sources',
    '',
    `[1] ${sources[0].title}. ${sources[0].url}`,
    `[2] ${sources[1].title}. ${sources[1].url}`,
    `[3] ${sources[2].title}. ${sources[2].url}`,
    `[4] ${sources[3].title}. ${sources[3].url}`,
  ].join('\n');

  const shipGate = evaluateShipGate(reportMarkdown, sources, quotes, tier);

  return {
    id: invId,
    vaultTag,
    query,
    tier,
    modality,
    status: shipGate.passed ? 'COMPLETED' : 'COMPLETED_WITH_WARNINGS',
    currentStepCode: steps[steps.length - 1].code,
    currentStepTitle: steps[steps.length - 1].title,
    progressFraction: 1,
    createdAtIso: '2026-11-27T14:40:00Z',
    steps,
    sources,
    quotes,
    contradictions,
    reportMarkdown,
    shipGate,
  };
}

export function dispatchMcpJsonRpc(
  method: string,
  params: Record<string, unknown>,
  investigations: InvestigationRecord[],
  onStartResearch?: (query: string, tier: PipelineTier, modality: Modality) => string,
): { result: unknown } {
  if (method === 'tools/list') {
    return {
      result: {
        tools: [
          { name: 'deep_research', description: 'Launch Light (5-step) or Full (16-step) investigation' },
          { name: 'search_vault', description: 'Search Room vault sources by keyword or DOI (limit <= 200)' },
          { name: 'verify_citations', description: 'Run Step 14.5 cite-check on a saved investigation report' },
          { name: 'get_research_status', description: 'Read current step progress and source/contradiction counts' },
        ],
      },
    };
  }

  if (method === 'tools/call') {
    const toolName = String(params.name ?? '');
    const args = (params.arguments ?? {}) as Record<string, unknown>;

    if (toolName === 'deep_research') {
      const query = String(args.query ?? '').trim();
      if (!query) return { result: { error: 'query is required' } };
      const tier: PipelineTier = String(args.tier ?? 'FULL').toUpperCase() === 'LIGHT' ? 'LIGHT' : 'FULL';
      const modalityRaw = String(args.modality ?? 'synthesize').toLowerCase();
      const modality: Modality =
        modalityRaw === 'collect' || modalityRaw === 'compare' || modalityRaw === 'forecast'
          ? modalityRaw
          : 'synthesize';
      const tag = onStartResearch ? onStartResearch(query, tier, modality) : mintVaultTag(query);
      return { result: { status: 'started', vault_tag: tag, tier, modality, query } };
    }

    if (toolName === 'search_vault') {
      const q = String(args.query ?? '').toLowerCase();
      const limit = Math.max(1, Math.min(200, Number(args.limit ?? 10)));
      const matches = investigations
        .flatMap((inv) => inv.sources)
        .filter(
          (s) =>
            !q ||
            s.title.toLowerCase().includes(q) ||
            s.summary.toLowerCase().includes(q) ||
            (s.doi?.toLowerCase().includes(q) ?? false),
        )
        .slice(0, limit)
        .map((s) => ({
          id: s.id,
          title: s.title,
          url: s.url,
          doi: s.doi,
          provider: s.provider,
          quality_score: Number(s.qualityScore.toFixed(3)),
        }));
      return { result: { count: matches.length, sources: matches } };
    }

    if (toolName === 'verify_citations') {
      const targetId = String(args.investigation_id ?? investigations[0]?.id ?? '');
      const inv = investigations.find((i) => i.id === targetId) ?? investigations[0];
      if (!inv) return { result: { error: 'No investigations in vault' } };
      const findings = verifyCitations(inv.reportMarkdown, inv.sources, inv.quotes);
      return {
        result: {
          investigation_id: inv.id,
          vault_tag: inv.vaultTag,
          total_bindings: findings.length,
          auto_pass: findings.filter((f) => f.verdict === 'auto-pass').length,
          unresolved: findings.filter((f) => f.verdict === 'unresolved').length,
          findings,
        },
      };
    }

    if (toolName === 'get_research_status') {
      const tag = String(args.vault_tag ?? '');
      const inv = (tag ? investigations.find((i) => i.vaultTag === tag) : investigations[0]) ?? null;
      if (!inv) return { result: { status: 'idle', message: 'Vault is empty' } };
      return {
        result: {
          investigation_id: inv.id,
          vault_tag: inv.vaultTag,
          tier: inv.tier,
          status: inv.status,
          current_step: `${inv.currentStepCode}: ${inv.currentStepTitle}`,
          progress_fraction: inv.progressFraction,
          source_count: inv.sources.length,
          contradiction_count: inv.contradictions.length,
        },
      };
    }
  }

  return { result: { error: `Unsupported method: ${method}` } };
}
