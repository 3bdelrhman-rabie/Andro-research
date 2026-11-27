import { useEffect, useRef, useState } from 'react';
import { Download } from 'lucide-react';
import { AndroidCodeView } from './components/AndroidCodeView.tsx';
import { DashboardView } from './components/DashboardView.tsx';
import { SettingsView } from './components/SettingsView.tsx';
import { VaultExplorerView } from './components/VaultExplorerView.tsx';
import {
  buildMarkdownExport,
  createSeedInvestigation,
  dispatchMcpJsonRpc,
  getStepsForTier,
  mintVaultTag,
} from './core/pipeline.ts';
import type {
  CompanionSettings,
  InvestigationRecord,
  McpLogEntry,
  Modality,
  PipelineTier,
} from './core/types.ts';

type NavView = 'dashboard' | 'vault' | 'android' | 'settings';

const DEFAULT_SETTINGS: CompanionSettings = {
  llmProvider: 'GEMINI',
  llmModel: 'gemini-2.5-flash',
  llmEndpoint: 'https://generativelanguage.googleapis.com/v1beta',
  llmApiKey: '',
  tavilyApiKey: '',
  braveApiKey: '',
  serperApiKey: '',
  enableOpenAlex: true,
  enableCrossref: true,
  enablePubMed: true,
  enableArxiv: true,
  academicPoliteEmail: '',
  mcpPort: 8080,
};

function nowTime(): string {
  return new Date().toTimeString().slice(0, 8);
}

const INITIAL_INVESTIGATION = createSeedInvestigation(
  'Solid-state lithium electrolyte dendrite mitigation benchmarks',
  'FULL',
  'synthesize',
  '8c4e12',
);

export default function App() {
  const [view, setView] = useState<NavView>('dashboard');
  const [investigations, setInvestigations] = useState<InvestigationRecord[]>([INITIAL_INVESTIGATION]);
  const [selectedId, setSelectedId] = useState<string>(INITIAL_INVESTIGATION.id);

  const [settings, setSettings] = useState<CompanionSettings>(() => {
    try {
      const saved = localStorage.getItem('hyperresearch_settings');
      return saved ? { ...DEFAULT_SETTINGS, ...JSON.parse(saved) } : DEFAULT_SETTINGS;
    } catch {
      return DEFAULT_SETTINGS;
    }
  });

  const [mcpRunning, setMcpRunning] = useState<boolean>(true);
  const [copiedConfig, setCopiedConfig] = useState<boolean>(false);
  const [mcpLogs, setMcpLogs] = useState<McpLogEntry[]>([
    {
      id: 'log-1',
      timestamp: '14:40:01',
      direction: 'SERVER',
      method: 'START',
      detail: 'Ktor CIO SSE MCP server listening on http://localhost:8080/sse',
    },
    {
      id: 'log-2',
      timestamp: '14:40:04',
      direction: 'SSE',
      method: 'CONNECT',
      detail: 'Registered tools: deep_research, search_vault, verify_citations, get_research_status',
    },
  ]);

  const timersRef = useRef<number[]>([]);

  useEffect(() => {
    try {
      localStorage.setItem('hyperresearch_settings', JSON.stringify(settings));
    } catch {
      // Ignore storage quota errors
    }
  }, [settings]);

  useEffect(() => {
    return () => {
      timersRef.current.forEach((id) => window.clearTimeout(id));
    };
  }, []);

  const selectedInvestigation =
    investigations.find((inv) => inv.id === selectedId) ?? investigations[0];

  const appendLog = (direction: McpLogEntry['direction'], method: string, detail: string) => {
    setMcpLogs((prev) => [
      {
        id: `log-${Date.now()}-${Math.random().toString(36).slice(2, 6)}`,
        timestamp: nowTime(),
        direction,
        method,
        detail,
      },
      ...prev.slice(0, 60),
    ]);
  };

  const handleToggleMcpServer = (nextRunning: boolean) => {
    setMcpRunning(nextRunning);
    if (nextRunning) {
      appendLog(
        'SERVER',
        'START',
        `Ktor CIO SSE MCP server listening on http://localhost:${settings.mcpPort}/sse`,
      );
    } else {
      appendLog('SERVER', 'STOP', 'Embedded Foreground Service MCP server stopped');
    }
  };

  const handleCopyMcpConfig = async () => {
    const config = JSON.stringify(
      {
        mcpServers: {
          hyperresearch: {
            transport: 'sse',
            url: `http://localhost:${settings.mcpPort}/sse`,
          },
        },
      },
      null,
      2,
    );
    try {
      await navigator.clipboard.writeText(config);
    } catch {
      // Clipboard fallback in non-focused contexts
    }
    setCopiedConfig(true);
    appendLog('OUT', 'CLIPBOARD', `Copied MCP SSE config for http://localhost:${settings.mcpPort}/sse`);
    window.setTimeout(() => setCopiedConfig(false), 1800);
  };

  const handleLaunchResearch = (query: string, tier: PipelineTier, modality: Modality): string => {
    const suffix = Math.random().toString(16).slice(2, 8);
    const finalized = createSeedInvestigation(query, tier, modality, suffix);
    const stepDefs = getStepsForTier(tier);

    const runningRecord: InvestigationRecord = {
      ...finalized,
      status: 'RUNNING',
      currentStepCode: stepDefs[0].code,
      currentStepTitle: stepDefs[0].title,
      progressFraction: 0.04,
      steps: stepDefs.map((s, idx) => ({
        code: s.code,
        order: s.order,
        title: s.title,
        stageTitle: s.stageTitle,
        status: idx === 0 ? 'RUNNING' : 'PENDING',
        summary: s.description,
      })),
    };

    setInvestigations((prev) => [runningRecord, ...prev]);
    setSelectedId(runningRecord.id);

    stepDefs.forEach((step, idx) => {
      const delayMs = (idx + 1) * 260;
      const t = window.setTimeout(() => {
        setInvestigations((prev) =>
          prev.map((inv) => {
            if (inv.id !== runningRecord.id) return inv;
            const isLast = idx === stepDefs.length - 1;
            const nextStep = stepDefs[idx + 1];
            return {
              ...inv,
              status: isLast ? finalized.status : 'RUNNING',
              currentStepCode: nextStep ? nextStep.code : step.code,
              currentStepTitle: nextStep ? nextStep.title : step.title,
              progressFraction: (idx + 1) / stepDefs.length,
              steps: inv.steps.map((s, sIdx) => ({
                ...s,
                status: sIdx <= idx ? 'DONE' : sIdx === idx + 1 ? 'RUNNING' : 'PENDING',
              })),
            };
          }),
        );
      }, delayMs);
      timersRef.current.push(t);
    });

    return mintVaultTag(query, suffix);
  };

  const handleRunMcpTool = (toolName: string, args: Record<string, unknown>): string => {
    appendLog('IN', `tools/call:${toolName}`, JSON.stringify(args));
    const response = dispatchMcpJsonRpc(
      'tools/call',
      { name: toolName, arguments: args },
      investigations,
      handleLaunchResearch,
    );
    const formatted = JSON.stringify(response.result, null, 2);
    appendLog('OUT', `tools/call:${toolName}`, `Dispatched ${formatted.length} bytes over /sse`);
    return formatted;
  };

  return (
    <div className="min-h-screen bg-slate-50 text-slate-900 flex flex-col">
      <header className="bg-white border-b border-slate-200 sticky top-0 z-20">
        <div className="max-w-7xl mx-auto px-6 h-16 flex items-center justify-between gap-8">
          <a
            href="#dashboard"
            onClick={(e) => {
              e.preventDefault();
              setView('dashboard');
            }}
            className="text-lg font-bold tracking-tight text-slate-900 whitespace-nowrap shrink-0"
          >
            Hyperresearch
          </a>

          <nav aria-label="Primary navigation" className="flex items-center gap-6 overflow-x-auto">
            {(
              [
                { id: 'dashboard', label: 'Dashboard' },
                { id: 'vault', label: 'Vault' },
                { id: 'android', label: 'Android Code' },
                { id: 'settings', label: 'Settings' },
              ] as { id: NavView; label: string }[]
            ).map((item) => (
              <button
                key={item.id}
                type="button"
                onClick={() => setView(item.id)}
                className={`text-sm font-medium transition-colors whitespace-nowrap shrink-0 py-1 border-b-2 ${
                  view === item.id
                    ? 'text-teal-700 border-teal-700'
                    : 'text-slate-600 border-transparent hover:text-slate-900'
                }`}
              >
                {item.label}
              </button>
            ))}
          </nav>

          <div className="flex items-center shrink-0">
            <button
              type="button"
              onClick={() => {
                const md = buildMarkdownExport(selectedInvestigation);
                const blob = new Blob([md], { type: 'text/markdown;charset=utf-8' });
                const url = URL.createObjectURL(blob);
                const a = document.createElement('a');
                a.href = url;
                a.download = `final_report_${selectedInvestigation.vaultTag}.md`;
                a.click();
                URL.revokeObjectURL(url);
              }}
              className="inline-flex items-center gap-2 px-4 py-2 text-xs font-medium text-white bg-slate-900 hover:bg-slate-800 rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              <Download className="w-3.5 h-3.5" />
              Export Vault .md
            </button>
          </div>
        </div>
      </header>

      <main className="flex-1 max-w-7xl w-full mx-auto px-6 py-8">
        {view === 'dashboard' && (
          <DashboardView
            investigations={investigations}
            selectedInvestigation={selectedInvestigation}
            onSelectInvestigation={setSelectedId}
            onLaunchResearch={handleLaunchResearch}
            mcpRunning={mcpRunning}
            mcpPort={settings.mcpPort}
            onChangePort={(port) => setSettings((s) => ({ ...s, mcpPort: port }))}
            onToggleMcpServer={handleToggleMcpServer}
            onCopyMcpConfig={handleCopyMcpConfig}
            copiedConfig={copiedConfig}
            mcpLogs={mcpLogs}
            onClearLogs={() => setMcpLogs([])}
            onRunMcpTool={handleRunMcpTool}
          />
        )}

        {view === 'vault' && (
          <VaultExplorerView
            investigations={investigations}
            selectedInvestigation={selectedInvestigation}
            onSelectInvestigation={setSelectedId}
          />
        )}

        {view === 'android' && <AndroidCodeView />}

        {view === 'settings' && (
          <SettingsView
            settings={settings}
            onUpdate={(patch) => setSettings((prev) => ({ ...prev, ...patch }))}
          />
        )}
      </main>
    </div>
  );
}
