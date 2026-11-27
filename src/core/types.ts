export type PipelineTier = 'LIGHT' | 'FULL';
export type Modality = 'collect' | 'synthesize' | 'compare' | 'forecast';
export type SourceTierKey = 'ground_truth' | 'institutional' | 'practitioner' | 'unknown' | 'commentary';
export type CiteVerdict = 'auto-pass' | 'needs-llm' | 'supported' | 'partially-supported' | 'unsupported' | 'unresolved';

export interface PipelineStepDef {
  code: string;
  order: number;
  title: string;
  stageNumber: 1 | 2 | 3 | 4;
  stageTitle: string;
  description: string;
  tiers: PipelineTier[];
}

export interface StepRunState {
  code: string;
  order: number;
  title: string;
  stageTitle: string;
  status: 'PENDING' | 'RUNNING' | 'DONE';
  summary: string;
}

export interface VaultSource {
  id: string;
  investigationId: string;
  title: string;
  url: string;
  doi?: string;
  year?: number;
  authors: string;
  venue: string;
  provider: 'openalex' | 'crossref' | 'pubmed' | 'arxiv' | 'tavily' | 'brave' | 'serper';
  sourceTier: SourceTierKey;
  utilityScore: number;
  authorityScore: number;
  centralityScore: number;
  qualityScore: number;
  isRetracted: boolean;
  summary: string;
  rawBody: string;
  untrustedWrappedBody: string;
}

export interface ExtractedQuote {
  id: string;
  investigationId: string;
  sourceId: string;
  quoteText: string;
  claimContext: string;
  verifiedInSource: boolean;
}

export interface ContradictionRecord {
  id: string;
  investigationId: string;
  topicLocus: string;
  proponentClaim: string;
  proponentSourceId: string;
  opponentClaim: string;
  opponentSourceId: string;
  tensionSummary: string;
  severity: 'HIGH' | 'MODERATE' | 'LOW';
  resolvedStatus: 'OPEN' | 'RECONCILED';
}

export interface ShipGateResult {
  passed: boolean;
  wordCount: number;
  citationCount: number;
  citationDensityPer1kWords: number;
  unresolvedCitations: number;
  retractedCitations: number;
  unverifiedQuotes: number;
  failures: string[];
}

export interface InvestigationRecord {
  id: string;
  vaultTag: string;
  query: string;
  tier: PipelineTier;
  modality: Modality;
  status: 'RUNNING' | 'COMPLETED' | 'COMPLETED_WITH_WARNINGS';
  currentStepCode: string;
  currentStepTitle: string;
  progressFraction: number;
  createdAtIso: string;
  steps: StepRunState[];
  sources: VaultSource[];
  quotes: ExtractedQuote[];
  contradictions: ContradictionRecord[];
  reportMarkdown: string;
  shipGate: ShipGateResult;
}

export interface McpLogEntry {
  id: string;
  timestamp: string;
  direction: 'SERVER' | 'SSE' | 'IN' | 'OUT';
  method: string;
  detail: string;
}

export interface CompanionSettings {
  llmProvider: 'GEMINI' | 'OPENAI' | 'ANTHROPIC' | 'OPENROUTER';
  llmModel: string;
  llmEndpoint: string;
  llmApiKey: string;
  tavilyApiKey: string;
  braveApiKey: string;
  serperApiKey: string;
  enableOpenAlex: boolean;
  enableCrossref: boolean;
  enablePubMed: boolean;
  enableArxiv: boolean;
  academicPoliteEmail: string;
  mcpPort: number;
}
