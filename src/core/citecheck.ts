import type { CiteVerdict, ExtractedQuote, PipelineTier, ShipGateResult, VaultSource } from './types.ts';

export interface CiteCheckFinding {
  sentence: string;
  citationMarker: string;
  resolvedSourceId: string | null;
  verdict: CiteVerdict;
  reason: string;
}

const SOURCES_HEADER_RE = /^##\s+(Sources|References)\b/im;
const SOURCES_ENTRY_RE = /^\s*\[(\d{1,3})]\s+(.+)$/;
const URL_RE = /https?:\/\/\S+/;
const NUMBERED_CITE_RE = /\[(\d{1,3}(?:\s*,\s*\d{1,3})*)]/g;
const WIKI_LINK_RE = /\[\[([a-zA-Z0-9._-]+)(?:\|[^\]]+)?]]/g;
const NUMBER_RE = /\d[\d,]*\.?\d*%?/g;
const WORD_RE = /[a-z0-9]{4,}/g;
const QUOTE_RE = /"([^"\n]{24,})"/g;

export function parseSourcesMapping(reportText: string, sources: VaultSource[]): Record<string, VaultSource | null> {
  const mapping: Record<string, VaultSource | null> = {};
  let inSources = false;

  for (const line of reportText.split(/\r?\n/)) {
    if (/^##\s+(Sources|References)\b/i.test(line)) {
      inSources = true;
      continue;
    }
    if (inSources && line.startsWith('## ')) break;
    if (!inSources) continue;

    const match = SOURCES_ENTRY_RE.exec(line);
    if (!match) continue;
    const num = match[1];
    const rest = match[2];
    const url = URL_RE.exec(rest)?.[0]?.replace(/[.,)]+$/, '') ?? null;
    const doiMatch = url?.match(/10\.\d{4,9}\/[-._;()/:A-Za-z0-9]+/)?.[0]?.toLowerCase() ?? null;

    let found: VaultSource | undefined;
    if (url) {
      found = sources.find((s) => s.url === url)
        ?? sources.find((s) => doiMatch && s.doi?.toLowerCase() === doiMatch);
    }
    if (!found) {
      const titlePrefix = rest.split('http')[0].replace(/^[ .\-\u2013]+|[ .\-\u2013]+$/g, '');
      if (titlePrefix) {
        found = sources.find((s) => s.title.toLowerCase() === titlePrefix.toLowerCase());
      }
    }
    mapping[num] = found ?? null;
  }

  return mapping;
}

export function verifyCitations(
  reportText: string,
  sources: VaultSource[],
  quotes: ExtractedQuote[],
): CiteCheckFinding[] {
  const numberedMap = parseSourcesMapping(reportText, sources);
  const sourceById = new Map(sources.map((s) => [s.id, s]));
  const quotesBySource = new Map<string, ExtractedQuote[]>();
  for (const q of quotes) {
    const arr = quotesBySource.get(q.sourceId) ?? [];
    arr.push(q);
    quotesBySource.set(q.sourceId, arr);
  }

  const body = reportText.split(SOURCES_HEADER_RE)[0] ?? '';
  const sentences = body
    .split(/(?<=[.!?])\s+(?=[A-Z])|\n+/)
    .map((s) => s.trim())
    .filter((s) => s.length > 0 && !s.startsWith('#') && !/^\s*\[\d+]:/.test(s));

  const findings: CiteCheckFinding[] = [];

  for (const sentence of sentences) {
    for (const m of sentence.matchAll(NUMBERED_CITE_RE)) {
      const nums = m[1].split(/\s*,\s*/);
      if (nums.some((n) => n.startsWith('0') && !(n in numberedMap))) continue;

      for (const n of nums) {
        if (!(n in numberedMap)) {
          findings.push({
            sentence,
            citationMarker: `[${n}]`,
            resolvedSourceId: null,
            verdict: 'unresolved',
            reason: 'no-sources-entry',
          });
        } else {
          const source = numberedMap[n];
          if (!source) {
            findings.push({
              sentence,
              citationMarker: `[${n}]`,
              resolvedSourceId: null,
              verdict: 'unresolved',
              reason: 'unresolved-entry',
            });
          } else {
            findings.push(triageBinding(sentence, `[${n}]`, source, quotesBySource.get(source.id) ?? []));
          }
        }
      }
    }

    for (const m of sentence.matchAll(WIKI_LINK_RE)) {
      const id = m[1];
      const source = sourceById.get(id);
      if (!source) {
        findings.push({
          sentence,
          citationMarker: `[[${id}]]`,
          resolvedSourceId: null,
          verdict: 'unresolved',
          reason: 'unknown-note-id',
        });
      } else {
        findings.push(triageBinding(sentence, `[[${id}]]`, source, quotesBySource.get(source.id) ?? []));
      }
    }
  }

  return findings;
}

function triageBinding(
  sentence: string,
  marker: string,
  source: VaultSource,
  sourceQuotes: ExtractedQuote[],
): CiteCheckFinding {
  if (source.isRetracted) {
    return {
      sentence,
      citationMarker: marker,
      resolvedSourceId: source.id,
      verdict: 'unsupported',
      reason: 'Source is marked retracted',
    };
  }

  const corpus = [source.title, source.summary, source.rawBody, ...sourceQuotes.map((q) => q.quoteText)].join(' ');
  const nums = Array.from(new Set(sentence.match(NUMBER_RE) ?? []));
  if (nums.length > 0) {
    const allMatch = nums.every((n) => corpus.includes(n));
    return {
      sentence,
      citationMarker: marker,
      resolvedSourceId: source.id,
      verdict: allMatch ? 'auto-pass' : 'needs-llm',
      reason: allMatch ? 'Numeric figures matched in vault source' : 'Numeric claim requires LLM semantic check',
    };
  }

  const sWords = new Set((sentence.toLowerCase().match(WORD_RE) ?? []));
  const cWords = new Set((corpus.toLowerCase().match(WORD_RE) ?? []));
  let overlap = 0;
  for (const w of sWords) {
    if (cWords.has(w)) overlap += 1;
  }
  const ratio = sWords.size === 0 ? 0 : overlap / sWords.size;

  return {
    sentence,
    citationMarker: marker,
    resolvedSourceId: source.id,
    verdict: ratio >= 0.45 && overlap >= 4 ? 'auto-pass' : 'needs-llm',
    reason:
      ratio >= 0.45 && overlap >= 4
        ? `Lexical overlap (${overlap} tokens) verified`
        : 'Requires semantic LLM entailment verification',
  };
}

export function evaluateShipGate(
  reportText: string,
  sources: VaultSource[],
  quotes: ExtractedQuote[],
  tier: PipelineTier,
): ShipGateResult {
  const body = reportText.split(SOURCES_HEADER_RE)[0] ?? '';
  const wordCount = body.trim().split(/\s+/).filter(Boolean).length;
  const citationMarkers = (body.match(/(\[\d{1,3}(?:\s*,\s*\d{1,3})*]|\[\[[a-zA-Z0-9._-]+(?:\|[^\]]+)?]])/g) ?? []).length;
  const citationDensityPer1kWords = wordCount > 0 ? (citationMarkers * 1000) / wordCount : 0;

  const findings = verifyCitations(reportText, sources, quotes);
  const unresolvedCitations = findings.filter((f) => f.verdict === 'unresolved').length;
  const retractedCitations = findings.filter((f) => f.reason.toLowerCase().includes('retracted')).length;

  const normalizedCorpus = [
    ...sources.flatMap((s) => [s.rawBody, s.summary]),
    ...quotes.map((q) => q.quoteText),
  ]
    .join('\n')
    .toLowerCase()
    .replace(/\s+/g, ' ');

  const inlineQuotes = Array.from(body.matchAll(QUOTE_RE))
    .map((m) => m[1].trim())
    .filter((q) => q.split(/\s+/).length >= 6);

  const unverifiedQuotes = inlineQuotes.filter(
    (q) => !normalizedCorpus.includes(q.toLowerCase().replace(/\s+/g, ' ')),
  ).length;

  const failures: string[] = [];
  const minWords = tier === 'LIGHT' ? 120 : 220;
  if (wordCount < minWords) {
    failures.push(`Report body too short (${wordCount} words < ${minWords} minimum for ${tier})`);
  }
  if (citationDensityPer1kWords < 9.0) {
    failures.push(`Citation density ${citationDensityPer1kWords.toFixed(1)}/1k below 9.0 floor`);
  }
  if (unresolvedCitations > 0) {
    failures.push(`${unresolvedCitations} unresolved citation marker(s)`);
  }
  if (retractedCitations > 0) {
    failures.push(`${retractedCitations} citation(s) point to retracted sources`);
  }
  if (unverifiedQuotes > 0) {
    failures.push(`${unverifiedQuotes} verbatim quote(s) failed vault check`);
  }

  return {
    passed: failures.length === 0,
    wordCount,
    citationCount: citationMarkers,
    citationDensityPer1kWords,
    unresolvedCitations,
    retractedCitations,
    unverifiedQuotes,
    failures,
  };
}
