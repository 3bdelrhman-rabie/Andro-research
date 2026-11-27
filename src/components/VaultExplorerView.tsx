import { useState } from 'react';
import { Download, ExternalLink, ShieldAlert, ShieldCheck } from 'lucide-react';
import { buildMarkdownExport } from '../core/pipeline.ts';
import type { InvestigationRecord } from '../core/types.ts';

interface VaultExplorerViewProps {
  investigations: InvestigationRecord[];
  selectedInvestigation: InvestigationRecord;
  onSelectInvestigation: (id: string) => void;
}

type VaultTab = 'report' | 'quotes' | 'contradictions' | 'corpus';

export function VaultExplorerView({
  investigations,
  selectedInvestigation,
  onSelectInvestigation,
}: VaultExplorerViewProps) {
  const [tab, setTab] = useState<VaultTab>('report');
  const [searchTerm, setSearchTerm] = useState('');

  const sourceById = new Map(selectedInvestigation.sources.map((s) => [s.id, s]));

  const filteredQuotes = selectedInvestigation.quotes.filter(
    (q) =>
      !searchTerm ||
      q.quoteText.toLowerCase().includes(searchTerm.toLowerCase()) ||
      q.claimContext.toLowerCase().includes(searchTerm.toLowerCase()),
  );

  const handleDownloadMarkdown = () => {
    const md = buildMarkdownExport(selectedInvestigation);
    const blob = new Blob([md], { type: 'text/markdown;charset=utf-8' });
    const url = URL.createObjectURL(blob);
    const a = document.createElement('a');
    a.href = url;
    a.download = `final_report_${selectedInvestigation.vaultTag}.md`;
    a.click();
    URL.revokeObjectURL(url);
  };

  return (
    <div className="space-y-6">
      <div className="bg-white border border-slate-200 rounded-xl p-6 flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div className="space-y-1 min-w-0">
          <div className="flex flex-wrap items-center gap-2 text-xs text-slate-500 tabular-nums">
            <span className="font-mono text-teal-700 font-medium">{selectedInvestigation.vaultTag}</span>
            <span aria-hidden="true">·</span>
            <span>{selectedInvestigation.tier}</span>
            <span aria-hidden="true">·</span>
            <span>{selectedInvestigation.modality}</span>
            <span aria-hidden="true">·</span>
            <span>{selectedInvestigation.shipGate.wordCount} words</span>
            <span aria-hidden="true">·</span>
            <span>{selectedInvestigation.shipGate.citationDensityPer1kWords.toFixed(1)} citations/1k</span>
          </div>
          <h1 className="text-xl font-semibold text-slate-900 tracking-tight truncate">
            {selectedInvestigation.query}
          </h1>
        </div>

        <div className="flex items-center gap-3 shrink-0">
          <select
            aria-label="Select vault investigation"
            value={selectedInvestigation.id}
            onChange={(e) => onSelectInvestigation(e.target.value)}
            className="px-3 py-2 text-xs font-mono border border-slate-300 rounded-lg bg-white text-slate-900"
          >
            {investigations.map((inv) => (
              <option key={inv.id} value={inv.id}>
                {inv.vaultTag}
              </option>
            ))}
          </select>

          <button
            type="button"
            onClick={handleDownloadMarkdown}
            className="inline-flex items-center gap-2 px-4 py-2 text-xs font-medium text-white bg-teal-700 hover:bg-teal-800 rounded-lg transition-colors whitespace-nowrap shrink-0"
          >
            <Download className="w-3.5 h-3.5" />
            Export .md
          </button>
        </div>
      </div>

      <div className="flex flex-wrap items-center justify-between gap-4">
        <div className="inline-flex p-1 bg-slate-100 rounded-lg border border-slate-200">
          {(
            [
              { id: 'report', label: 'Final Report' },
              { id: 'quotes', label: `Quotes & Sources (${selectedInvestigation.quotes.length})` },
              { id: 'contradictions', label: `Contradictions (${selectedInvestigation.contradictions.length})` },
              { id: 'corpus', label: `Untrusted Corpus (${selectedInvestigation.sources.length})` },
            ] as { id: VaultTab; label: string }[]
          ).map((item) => (
            <button
              key={item.id}
              type="button"
              onClick={() => setTab(item.id)}
              className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
                tab === item.id
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              {item.label}
            </button>
          ))}
        </div>

        {tab === 'quotes' && (
          <input
            type="search"
            value={searchTerm}
            onChange={(e) => setSearchTerm(e.target.value)}
            placeholder="Filter verified quotes..."
            className="w-64 px-3 py-1.5 text-xs border border-slate-300 rounded-lg bg-white text-slate-900"
          />
        )}
      </div>

      {tab === 'report' && (
        <div className="grid grid-cols-1 lg:grid-cols-12 gap-6">
          <div className="lg:col-span-8 bg-white border border-slate-200 rounded-xl p-6">
            <pre className="whitespace-pre-wrap font-sans text-sm leading-relaxed text-slate-800">
              {selectedInvestigation.reportMarkdown}
            </pre>
          </div>
          <aside className="lg:col-span-4 bg-white border border-slate-200 rounded-xl p-6 space-y-4 h-fit">
            <div className="flex items-center gap-2">
              {selectedInvestigation.shipGate.passed ? (
                <ShieldCheck className="w-5 h-5 text-emerald-700" />
              ) : (
                <ShieldAlert className="w-5 h-5 text-amber-700" />
              )}
              <h2 className="text-base font-semibold text-slate-900">
                Ship Gate: {selectedInvestigation.shipGate.passed ? 'Passed' : 'Warnings'}
              </h2>
            </div>

            <dl className="divide-y divide-slate-100 text-xs">
              <div className="py-2.5 flex justify-between">
                <dt className="text-slate-500">Report word count</dt>
                <dd className="font-mono font-medium text-slate-900 tabular-nums">
                  {selectedInvestigation.shipGate.wordCount}
                </dd>
              </div>
              <div className="py-2.5 flex justify-between">
                <dt className="text-slate-500">Citation density</dt>
                <dd className="font-mono font-medium text-slate-900 tabular-nums">
                  {selectedInvestigation.shipGate.citationDensityPer1kWords.toFixed(1)} / 1k words
                </dd>
              </div>
              <div className="py-2.5 flex justify-between">
                <dt className="text-slate-500">Unresolved citations</dt>
                <dd className="font-mono font-medium text-slate-900 tabular-nums">
                  {selectedInvestigation.shipGate.unresolvedCitations}
                </dd>
              </div>
              <div className="py-2.5 flex justify-between">
                <dt className="text-slate-500">Retracted citations</dt>
                <dd className="font-mono font-medium text-slate-900 tabular-nums">
                  {selectedInvestigation.shipGate.retractedCitations}
                </dd>
              </div>
              <div className="py-2.5 flex justify-between">
                <dt className="text-slate-500">Unverified quotes</dt>
                <dd className="font-mono font-medium text-slate-900 tabular-nums">
                  {selectedInvestigation.shipGate.unverifiedQuotes}
                </dd>
              </div>
            </dl>
          </aside>
        </div>
      )}

      {tab === 'quotes' && (
        <div className="space-y-4">
          {filteredQuotes.map((quote) => {
            const src = sourceById.get(quote.sourceId);
            return (
              <div
                key={quote.id}
                className="bg-white border border-slate-200 rounded-xl p-5 grid grid-cols-1 md:grid-cols-2 gap-6"
              >
                <div className="space-y-2">
                  <div className="text-xs font-medium text-teal-700">
                    Verified Vault Quote · {quote.verifiedInSource ? 'Exact Span Match' : 'Needs Review'}
                  </div>
                  <blockquote className="text-sm text-slate-800 leading-relaxed">
                    &ldquo;{quote.quoteText}&rdquo;
                  </blockquote>
                  <div className="text-xs text-slate-500">{quote.claimContext}</div>
                </div>

                <div className="space-y-2 md:border-l md:border-slate-100 md:pl-6">
                  <div className="text-xs text-slate-500 tabular-nums">
                    {src?.provider.toUpperCase()} · {src?.sourceTier} · Quality{' '}
                    <span className="font-mono text-slate-900 font-medium">
                      {src ? src.qualityScore.toFixed(2) : '0.60'}
                    </span>
                  </div>
                  <div className="text-sm font-semibold text-slate-900">{src?.title ?? quote.sourceId}</div>
                  {src?.url && (
                    <a
                      href={src.url}
                      target="_blank"
                      rel="noreferrer"
                      className="inline-flex items-center gap-1.5 text-xs font-mono text-teal-700 hover:underline break-all"
                    >
                      {src.url}
                      <ExternalLink className="w-3 h-3 shrink-0" />
                    </a>
                  )}
                  {src?.doi && (
                    <div className="text-xs font-mono text-slate-500">DOI: {src.doi}</div>
                  )}
                </div>
              </div>
            );
          })}
        </div>
      )}

      {tab === 'contradictions' && (
        <div className="space-y-4">
          {selectedInvestigation.contradictions.map((c) => (
            <div key={c.id} className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
              <div className="flex flex-wrap items-center justify-between gap-2">
                <h3 className="text-base font-semibold text-slate-900">{c.topicLocus}</h3>
                <span className="text-xs font-mono text-slate-600">
                  Severity: {c.severity} · {c.resolvedStatus}
                </span>
              </div>

              <div className="grid grid-cols-1 md:grid-cols-2 gap-6 pt-2 border-t border-slate-100">
                <div className="space-y-1">
                  <div className="text-xs font-medium text-slate-500">
                    Proponent ({c.proponentSourceId})
                  </div>
                  <p className="text-sm text-slate-800">{c.proponentClaim}</p>
                </div>
                <div className="space-y-1">
                  <div className="text-xs font-medium text-slate-500">
                    Opponent ({c.opponentSourceId})
                  </div>
                  <p className="text-sm text-slate-800">{c.opponentClaim}</p>
                </div>
              </div>

              <div className="pt-3 border-t border-slate-100 text-xs text-slate-700">
                <span className="font-semibold text-slate-900">Reconciliation: </span>
                {c.tensionSummary}
              </div>
            </div>
          ))}
        </div>
      )}

      {tab === 'corpus' && (
        <div className="space-y-4">
          {selectedInvestigation.sources.map((src) => (
            <div key={src.id} className="bg-white border border-slate-200 rounded-xl p-5 space-y-3">
              <div className="flex flex-wrap items-center justify-between gap-2 text-xs text-slate-500 tabular-nums">
                <span>
                  {src.provider.toUpperCase()} · {src.venue || 'Web'} · {src.year ?? 'n.d.'}
                </span>
                <span className="font-mono text-slate-900">
                  Quality {src.qualityScore.toFixed(3)} · Retracted: {src.isRetracted ? 'YES' : 'No'}
                </span>
              </div>
              <h3 className="text-sm font-semibold text-slate-900">{src.title}</h3>
              <pre className="p-3 bg-slate-950 text-slate-200 rounded-lg text-[11px] font-mono overflow-x-auto whitespace-pre-wrap">
                {src.untrustedWrappedBody}
              </pre>
            </div>
          ))}
        </div>
      )}
    </div>
  );
}
