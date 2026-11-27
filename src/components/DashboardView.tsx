import { useState } from 'react';
import { Check, Copy, Play, Square, Terminal, Trash2 } from 'lucide-react';
import type {
  InvestigationRecord,
  McpLogEntry,
  Modality,
  PipelineTier,
} from '../core/types.ts';

interface DashboardViewProps {
  investigations: InvestigationRecord[];
  selectedInvestigation: InvestigationRecord;
  onSelectInvestigation: (id: string) => void;
  onLaunchResearch: (query: string, tier: PipelineTier, modality: Modality) => void;
  mcpRunning: boolean;
  mcpPort: number;
  onChangePort: (port: number) => void;
  onToggleMcpServer: (running: boolean) => void;
  onCopyMcpConfig: () => void;
  copiedConfig: boolean;
  mcpLogs: McpLogEntry[];
  onClearLogs: () => void;
  onRunMcpTool: (toolName: string, args: Record<string, unknown>) => string;
}

const MODALITIES: { id: Modality; label: string }[] = [
  { id: 'collect', label: 'Collect' },
  { id: 'synthesize', label: 'Synthesize' },
  { id: 'compare', label: 'Compare' },
  { id: 'forecast', label: 'Forecast' },
];

export function DashboardView({
  investigations,
  selectedInvestigation,
  onSelectInvestigation,
  onLaunchResearch,
  mcpRunning,
  mcpPort,
  onChangePort,
  onToggleMcpServer,
  onCopyMcpConfig,
  copiedConfig,
  mcpLogs,
  onClearLogs,
  onRunMcpTool,
}: DashboardViewProps) {
  const [queryInput, setQueryInput] = useState('');
  const [tier, setTier] = useState<PipelineTier>('FULL');
  const [modality, setModality] = useState<Modality>('synthesize');
  const [toolName, setToolName] = useState<string>('search_vault');
  const [toolArg, setToolArg] = useState<string>('garnet');
  const [toolOutput, setToolOutput] = useState<string>('');

  const handleSubmitResearch = (e: React.FormEvent) => {
    e.preventDefault();
    if (!queryInput.trim()) return;
    onLaunchResearch(queryInput.trim(), tier, modality);
    setQueryInput('');
  };

  const handleTestTool = () => {
    const args: Record<string, unknown> =
      toolName === 'deep_research'
        ? { query: toolArg || 'Solid-state electrolytes', tier: 'LIGHT', modality: 'synthesize' }
        : toolName === 'search_vault'
          ? { query: toolArg, limit: 10 }
          : toolName === 'verify_citations'
            ? { investigation_id: selectedInvestigation.id }
            : { vault_tag: selectedInvestigation.vaultTag };
    const result = onRunMcpTool(toolName, args);
    setToolOutput(result);
  };

  return (
    <div className="space-y-8">
      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-stretch">
        <section className="lg:col-span-7 bg-white border border-slate-200 rounded-xl p-6 flex flex-col justify-between">
          <div className="space-y-5">
            <div className="flex items-start justify-between gap-4">
              <div>
                <h1 className="text-xl font-semibold text-slate-900 tracking-tight">
                  16-Step Deep Research Launcher
                </h1>
                <p className="mt-1 text-sm text-slate-600">
                  Orchestrates Coroutines/Flow stages across breadth search, contradiction mapping, full-text extraction, and Ship Gate citation verification.
                </p>
              </div>
              <span className="text-xs font-mono text-slate-500 tabular-nums whitespace-nowrap shrink-0">
                {tier === 'LIGHT' ? '5 steps' : '17 steps (1–16 + 14.5)'}
              </span>
            </div>

            <form onSubmit={handleSubmitResearch} className="space-y-4">
              <div>
                <label htmlFor="research-query" className="block text-xs font-medium text-slate-700 mb-1.5">
                  Canonical Research Query
                </label>
                <textarea
                  id="research-query"
                  rows={2}
                  value={queryInput}
                  onChange={(e) => setQueryInput(e.target.value)}
                  placeholder="e.g., Evaluate perovskite-silicon tandem degradation mechanisms under damp-heat IEC 61215 testing"
                  className="w-full rounded-lg border border-slate-300 bg-white px-3.5 py-2.5 text-sm text-slate-900 placeholder:text-slate-400 focus:border-teal-700 focus:outline-none focus:ring-2 focus:ring-teal-700/15"
                />
              </div>

              <div className="grid grid-cols-1 sm:grid-cols-2 gap-4">
                <div>
                  <span className="block text-xs font-medium text-slate-700 mb-1.5">Pipeline Tier</span>
                  <div className="inline-flex p-1 bg-slate-100 rounded-lg border border-slate-200">
                    {(['LIGHT', 'FULL'] as PipelineTier[]).map((t) => (
                      <button
                        key={t}
                        type="button"
                        onClick={() => setTier(t)}
                        className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
                          tier === t
                            ? 'bg-white text-slate-900 shadow-xs'
                            : 'text-slate-600 hover:text-slate-900'
                        }`}
                      >
                        {t === 'LIGHT' ? 'Light (5-Step)' : 'Full (16-Step)'}
                      </button>
                    ))}
                  </div>
                </div>

                <div>
                  <span className="block text-xs font-medium text-slate-700 mb-1.5">Synthesis Modality</span>
                  <div className="inline-flex flex-wrap p-1 bg-slate-100 rounded-lg border border-slate-200">
                    {MODALITIES.map((m) => (
                      <button
                        key={m.id}
                        type="button"
                        onClick={() => setModality(m.id)}
                        className={`px-2.5 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
                          modality === m.id
                            ? 'bg-white text-slate-900 shadow-xs'
                            : 'text-slate-600 hover:text-slate-900'
                        }`}
                      >
                        {m.label}
                      </button>
                    ))}
                  </div>
                </div>
              </div>

              <div className="pt-1 flex items-center justify-between gap-4">
                <span className="text-xs text-slate-500">
                  External sources wrapped in <code className="text-slate-700">&lt;untrusted-source&gt;</code>
                </span>
                <button
                  type="submit"
                  disabled={!queryInput.trim()}
                  className="inline-flex items-center gap-2 px-4 py-2 text-sm font-medium text-white bg-teal-700 rounded-lg hover:bg-teal-800 disabled:opacity-45 disabled:cursor-not-allowed transition-colors whitespace-nowrap shrink-0"
                >
                  <Play className="w-4 h-4" />
                  Run {tier === 'LIGHT' ? '5-Step' : '16-Step'} Pipeline
                </button>
              </div>
            </form>
          </div>

          <div className="mt-6 pt-5 border-t border-slate-200">
            <div className="flex items-center justify-between text-xs text-slate-600 mb-2">
              <span className="font-medium text-slate-800">
                Active Run: <span className="font-mono text-teal-700">{selectedInvestigation.vaultTag}</span>
              </span>
              <span className="tabular-nums font-mono">
                {Math.round(selectedInvestigation.progressFraction * 100)}% · Step {selectedInvestigation.currentStepCode}
              </span>
            </div>
            <div className="w-full h-2 bg-slate-100 rounded-full overflow-hidden">
              <div
                className="h-full bg-teal-700 transition-all duration-200"
                style={{ width: `${Math.round(selectedInvestigation.progressFraction * 100)}%` }}
              />
            </div>
            <div className="mt-2.5 flex flex-wrap items-center gap-x-3 gap-y-1 text-xs text-slate-500 tabular-nums">
              <span>{selectedInvestigation.status}</span>
              <span aria-hidden="true">·</span>
              <span>{selectedInvestigation.sources.length} sources</span>
              <span aria-hidden="true">·</span>
              <span>{selectedInvestigation.contradictions.length} contradictions</span>
              <span aria-hidden="true">·</span>
              <span>{selectedInvestigation.quotes.length} verified quotes</span>
            </div>
          </div>
        </section>

        <section className="lg:col-span-5 bg-white border border-slate-200 rounded-xl p-6 flex flex-col justify-between space-y-5">
          <div className="space-y-4">
            <div className="flex items-start justify-between gap-4">
              <div>
                <h2 className="text-lg font-semibold text-slate-900 tracking-tight">
                  MCP SSE Server Control
                </h2>
                <p className="mt-0.5 text-xs text-slate-500">
                  Embedded Ktor CIO server in Android Foreground Service
                </p>
              </div>
              <button
                type="button"
                onClick={() => onToggleMcpServer(!mcpRunning)}
                className={`inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium rounded-lg border transition-colors whitespace-nowrap shrink-0 ${
                  mcpRunning
                    ? 'border-red-200 bg-red-50 text-red-700 hover:bg-red-100'
                    : 'border-teal-700 bg-teal-700 text-white hover:bg-teal-800'
                }`}
              >
                {mcpRunning ? <Square className="w-3.5 h-3.5" /> : <Play className="w-3.5 h-3.5" />}
                {mcpRunning ? 'Stop Server' : 'Start Server'}
              </button>
            </div>

            <div className="flex items-center justify-between gap-3 py-2.5 px-3 bg-slate-50 border border-slate-200 rounded-lg text-xs">
              <div className="flex items-center gap-2 min-w-0">
                {mcpRunning && (
                  <span className="w-2 h-2 rounded-full bg-emerald-600 shrink-0" aria-hidden="true" />
                )}
                <span className={mcpRunning ? 'font-medium text-emerald-700' : 'text-slate-600'}>
                  {mcpRunning ? 'Listening' : 'Stopped'}
                </span>
                <span aria-hidden="true" className="text-slate-300">·</span>
                <code className="font-mono text-slate-800 truncate tabular-nums">
                  http://localhost:{mcpPort}/sse
                </code>
              </div>
              <div className="flex items-center gap-1.5 shrink-0">
                <label htmlFor="mcp-port" className="text-slate-500">Port</label>
                <input
                  id="mcp-port"
                  type="number"
                  min={1024}
                  max={65535}
                  disabled={mcpRunning}
                  value={mcpPort}
                  onChange={(e) => onChangePort(Number(e.target.value) || 8080)}
                  className="w-20 px-2 py-1 text-xs font-mono tabular-nums border border-slate-300 rounded bg-white disabled:bg-slate-100 text-slate-900"
                />
              </div>
            </div>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={onCopyMcpConfig}
                className="flex-1 inline-flex items-center justify-center gap-2 px-3.5 py-2 text-xs font-medium text-slate-900 bg-slate-100 hover:bg-slate-200 border border-slate-200 rounded-lg transition-colors whitespace-nowrap shrink-0"
              >
                {copiedConfig ? <Check className="w-3.5 h-3.5 text-emerald-700" /> : <Copy className="w-3.5 h-3.5" />}
                {copiedConfig ? 'Copied SSE Config' : 'Copy MCP SSE Config'}
              </button>
              <button
                type="button"
                onClick={onClearLogs}
                aria-label="Clear MCP logs"
                className="inline-flex items-center gap-1.5 px-3 py-2 text-xs font-medium text-slate-600 hover:text-slate-900 border border-slate-200 rounded-lg transition-colors whitespace-nowrap shrink-0"
              >
                <Trash2 className="w-3.5 h-3.5" />
                Clear Logs
              </button>
            </div>

            <div className="space-y-2">
              <div className="flex items-center justify-between text-xs text-slate-600">
                <span className="font-medium">Test Registered MCP Tools</span>
                <span className="font-mono text-slate-400">POST /messages</span>
              </div>
              <div className="flex items-center gap-2">
                <select
                  aria-label="MCP tool name"
                  value={toolName}
                  onChange={(e) => setToolName(e.target.value)}
                  className="px-2.5 py-1.5 text-xs font-mono border border-slate-300 rounded-lg bg-white text-slate-900"
                >
                  <option value="search_vault">search_vault</option>
                  <option value="verify_citations">verify_citations</option>
                  <option value="get_research_status">get_research_status</option>
                  <option value="deep_research">deep_research</option>
                </select>
                <input
                  type="text"
                  value={toolArg}
                  onChange={(e) => setToolArg(e.target.value)}
                  placeholder="Query / argument"
                  className="flex-1 min-w-0 px-2.5 py-1.5 text-xs border border-slate-300 rounded-lg bg-white text-slate-900"
                />
                <button
                  type="button"
                  onClick={handleTestTool}
                  className="px-3 py-1.5 text-xs font-medium text-white bg-slate-900 hover:bg-slate-800 rounded-lg transition-colors whitespace-nowrap shrink-0"
                >
                  Invoke
                </button>
              </div>
              {toolOutput && (
                <pre className="p-2.5 bg-slate-900 text-slate-100 rounded-lg text-[11px] font-mono overflow-x-auto max-h-28">
                  {toolOutput}
                </pre>
              )}
            </div>
          </div>

          <div className="pt-3 border-t border-slate-200">
            <div className="flex items-center gap-1.5 text-xs font-medium text-slate-700 mb-2">
              <Terminal className="w-3.5 h-3.5 text-slate-500" />
              <span>Live Connection & JSON-RPC Logs</span>
            </div>
            <div className="bg-slate-950 text-slate-200 rounded-lg p-3 h-32 overflow-y-auto font-mono text-[11px] space-y-1">
              {mcpLogs.length === 0 ? (
                <div className="text-slate-500">No SSE sessions logged yet. Start the server or invoke a tool.</div>
              ) : (
                mcpLogs.map((log) => (
                  <div key={log.id} className="leading-relaxed">
                    <span className="text-slate-500 tabular-nums">[{log.timestamp}]</span>{' '}
                    <span className="text-teal-400">{log.direction}/{log.method}</span>{' '}
                    <span className="text-slate-200">{log.detail}</span>
                  </div>
                ))
              )}
            </div>
          </div>
        </section>
      </div>

      <section className="bg-white border border-slate-200 rounded-xl p-6 space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-4">
          <div>
            <h2 className="text-lg font-semibold text-slate-900 tracking-tight">
              Pipeline Step Execution
            </h2>
            <p className="text-sm text-slate-600">
              {selectedInvestigation.query}
            </p>
          </div>
          <div className="flex items-center gap-2">
            <label htmlFor="inv-select" className="text-xs font-medium text-slate-600">
              Investigation
            </label>
            <select
              id="inv-select"
              value={selectedInvestigation.id}
              onChange={(e) => onSelectInvestigation(e.target.value)}
              className="px-3 py-1.5 text-xs font-mono border border-slate-300 rounded-lg bg-white text-slate-900"
            >
              {investigations.map((inv) => (
                <option key={inv.id} value={inv.id}>
                  {inv.vaultTag} ({inv.tier})
                </option>
              ))}
            </select>
          </div>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left border-collapse text-sm">
            <thead>
              <tr className="border-b border-slate-200 text-xs text-slate-500">
                <th className="py-2.5 pr-4 font-medium">Step</th>
                <th className="py-2.5 pr-4 font-medium">Stage</th>
                <th className="py-2.5 pr-4 font-medium">Execution Summary</th>
                <th className="py-2.5 font-medium text-right">Status</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-slate-100">
              {selectedInvestigation.steps.map((step) => (
                <tr key={step.code} className="hover:bg-slate-50/80 transition-colors">
                  <td className="py-2.5 pr-4 whitespace-nowrap font-medium text-slate-900 tabular-nums">
                    <span className="font-mono text-xs text-slate-500 mr-2">{step.code.padStart(2, '0')}</span>
                    {step.title}
                  </td>
                  <td className="py-2.5 pr-4 whitespace-nowrap text-xs text-slate-500">
                    {step.stageTitle}
                  </td>
                  <td className="py-2.5 pr-4 text-xs text-slate-600">
                    {step.summary}
                  </td>
                  <td className="py-2.5 text-right whitespace-nowrap font-mono text-xs tabular-nums">
                    <span
                      className={
                        step.status === 'DONE'
                          ? 'text-emerald-700 font-medium'
                          : step.status === 'RUNNING'
                            ? 'text-amber-700 font-medium'
                            : 'text-slate-400'
                      }
                    >
                      {step.status}
                    </span>
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </section>
    </div>
  );
}
