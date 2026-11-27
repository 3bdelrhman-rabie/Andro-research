import type { CompanionSettings } from '../core/types.ts';

interface SettingsViewProps {
  settings: CompanionSettings;
  onUpdate: (patch: Partial<CompanionSettings>) => void;
}

const PROVIDERS: {
  id: CompanionSettings['llmProvider'];
  label: string;
  defaultModel: string;
  defaultEndpoint: string;
}[] = [
  {
    id: 'GEMINI',
    label: 'Google Gemini',
    defaultModel: 'gemini-2.5-flash',
    defaultEndpoint: 'https://generativelanguage.googleapis.com/v1beta',
  },
  {
    id: 'OPENAI',
    label: 'OpenAI',
    defaultModel: 'gpt-4.1-mini',
    defaultEndpoint: 'https://api.openai.com/v1/chat/completions',
  },
  {
    id: 'ANTHROPIC',
    label: 'Anthropic',
    defaultModel: 'claude-sonnet-4-20250514',
    defaultEndpoint: 'https://api.anthropic.com/v1/messages',
  },
  {
    id: 'OPENROUTER',
    label: 'OpenRouter',
    defaultModel: 'google/gemini-2.5-flash',
    defaultEndpoint: 'https://openrouter.ai/api/v1/chat/completions',
  },
];

export function SettingsView({ settings, onUpdate }: SettingsViewProps) {
  return (
    <div className="grid grid-cols-1 lg:grid-cols-2 gap-6">
      <section className="bg-white border border-slate-200 rounded-xl p-6 space-y-5">
        <div>
          <h1 className="text-lg font-semibold text-slate-900">LLM Synthesis &amp; Critic Provider</h1>
          <p className="mt-1 text-xs text-slate-500">
            Used by Stage 2 Critics, Stage 3 Depth Analysis, Stage 4 Synthesis, and Step 14 Patcher.
          </p>
        </div>

        <div className="flex flex-wrap gap-1.5 p-1 bg-slate-100 rounded-lg border border-slate-200">
          {PROVIDERS.map((p) => (
            <button
              key={p.id}
              type="button"
              onClick={() =>
                onUpdate({
                  llmProvider: p.id,
                  llmModel: p.defaultModel,
                  llmEndpoint: p.defaultEndpoint,
                })
              }
              className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
                settings.llmProvider === p.id
                  ? 'bg-white text-slate-900 shadow-xs'
                  : 'text-slate-600 hover:text-slate-900'
              }`}
            >
              {p.label}
            </button>
          ))}
        </div>

        <div className="space-y-4">
          <div>
            <label htmlFor="llm-key" className="block text-xs font-medium text-slate-700 mb-1">
              {settings.llmProvider} API Key (stored in Android EncryptedSharedPreferences)
            </label>
            <input
              id="llm-key"
              type="password"
              value={settings.llmApiKey}
              onChange={(e) => onUpdate({ llmApiKey: e.target.value })}
              placeholder="sk-... or AIza..."
              className="w-full px-3 py-2 text-xs font-mono border border-slate-300 rounded-lg bg-white text-slate-900"
            />
          </div>

          <div>
            <label htmlFor="llm-model" className="block text-xs font-medium text-slate-700 mb-1">
              Model ID
            </label>
            <input
              id="llm-model"
              type="text"
              value={settings.llmModel}
              onChange={(e) => onUpdate({ llmModel: e.target.value })}
              className="w-full px-3 py-2 text-xs font-mono border border-slate-300 rounded-lg bg-white text-slate-900"
            />
          </div>

          <div>
            <label htmlFor="llm-endpoint" className="block text-xs font-medium text-slate-700 mb-1">
              API Endpoint
            </label>
            <input
              id="llm-endpoint"
              type="url"
              value={settings.llmEndpoint}
              onChange={(e) => onUpdate({ llmEndpoint: e.target.value })}
              className="w-full px-3 py-2 text-xs font-mono border border-slate-300 rounded-lg bg-white text-slate-900"
            />
          </div>
        </div>
      </section>

      <section className="bg-white border border-slate-200 rounded-xl p-6 space-y-5">
        <div>
          <h2 className="text-lg font-semibold text-slate-900">Web Search &amp; Academic APIs</h2>
          <p className="mt-1 text-xs text-slate-500">
            Configure commercial web search keys and free scholarly providers for Step 2 Width Sweep.
          </p>
        </div>

        <div className="space-y-3">
          <div>
            <label htmlFor="tavily-key" className="block text-xs font-medium text-slate-700 mb-1">
              Tavily API Key
            </label>
            <input
              id="tavily-key"
              type="password"
              value={settings.tavilyApiKey}
              onChange={(e) => onUpdate({ tavilyApiKey: e.target.value })}
              placeholder="tvly-..."
              className="w-full px-3 py-2 text-xs font-mono border border-slate-300 rounded-lg bg-white text-slate-900"
            />
          </div>

          <div>
            <label htmlFor="brave-key" className="block text-xs font-medium text-slate-700 mb-1">
              Brave Search API Key
            </label>
            <input
              id="brave-key"
              type="password"
              value={settings.braveApiKey}
              onChange={(e) => onUpdate({ braveApiKey: e.target.value })}
              placeholder="BSA..."
              className="w-full px-3 py-2 text-xs font-mono border border-slate-300 rounded-lg bg-white text-slate-900"
            />
          </div>

          <div>
            <label htmlFor="serper-key" className="block text-xs font-medium text-slate-700 mb-1">
              Serper.dev API Key
            </label>
            <input
              id="serper-key"
              type="password"
              value={settings.serperApiKey}
              onChange={(e) => onUpdate({ serperApiKey: e.target.value })}
              placeholder="serper-..."
              className="w-full px-3 py-2 text-xs font-mono border border-slate-300 rounded-lg bg-white text-slate-900"
            />
          </div>
        </div>

        <div className="pt-4 border-t border-slate-200 space-y-2.5">
          <div className="text-xs font-medium text-slate-700">Free Scholarly Providers</div>
          {(
            [
              { key: 'enableOpenAlex', label: 'OpenAlex Works API (inverted-index abstracts)' },
              { key: 'enableCrossref', label: 'Crossref Metadata API (JATS stripped)' },
              { key: 'enablePubMed', label: 'PubMed E-utilities (esearch + esummary)' },
              { key: 'enableArxiv', label: 'arXiv Atom API (abstracts + OA PDF links)' },
            ] as const
          ).map((item) => (
            <label key={item.key} className="flex items-center justify-between py-1 text-xs text-slate-700">
              <span>{item.label}</span>
              <input
                type="checkbox"
                checked={settings[item.key]}
                onChange={(e) => onUpdate({ [item.key]: e.target.checked })}
                className="h-4 w-4 accent-teal-700"
              />
            </label>
          ))}

          <div className="pt-2">
            <label htmlFor="polite-email" className="block text-xs font-medium text-slate-700 mb-1">
              Polite Pool Email (OpenAlex / Crossref)
            </label>
            <input
              id="polite-email"
              type="email"
              value={settings.academicPoliteEmail}
              onChange={(e) => onUpdate({ academicPoliteEmail: e.target.value })}
              placeholder="researcher@example.edu"
              className="w-full px-3 py-2 text-xs border border-slate-300 rounded-lg bg-white text-slate-900"
            />
          </div>
        </div>
      </section>
    </div>
  );
}
