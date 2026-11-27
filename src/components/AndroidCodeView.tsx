import { useMemo, useState } from 'react';
import { Check, Copy, FileCode2 } from 'lucide-react';
import { ANDROID_PROJECT_FILES, type AndroidSourceFile } from '../core/androidProjectFiles.ts';

const CATEGORIES: ('All' | AndroidSourceFile['category'])[] = [
  'All',
  'MCP Server (Ktor SSE)',
  '16-Step Pipeline Engine',
  'Room Vault & Settings',
  'Network & Security',
  'Jetpack Compose UI',
  'Gradle & Manifest',
  'Unit Tests',
];

export function AndroidCodeView() {
  const [category, setCategory] = useState<'All' | AndroidSourceFile['category']>('All');
  const [search, setSearch] = useState('');
  const [selectedPath, setSelectedPath] = useState(ANDROID_PROJECT_FILES[0].path);
  const [copied, setCopied] = useState(false);

  const filteredFiles = useMemo(() => {
    return ANDROID_PROJECT_FILES.filter((f) => {
      const catMatch = category === 'All' || f.category === category;
      const q = search.trim().toLowerCase();
      const textMatch = !q || f.path.toLowerCase().includes(q) || f.content.toLowerCase().includes(q);
      return catMatch && textMatch;
    });
  }, [category, search]);

  const activeFile =
    ANDROID_PROJECT_FILES.find((f) => f.path === selectedPath) ?? filteredFiles[0] ?? ANDROID_PROJECT_FILES[0];

  const handleCopyFile = async () => {
    await navigator.clipboard.writeText(activeFile.content);
    setCopied(true);
    setTimeout(() => setCopied(false), 1800);
  };

  return (
    <div className="space-y-6">
      <div className="bg-white border border-slate-200 rounded-xl p-6 flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <h1 className="text-xl font-semibold text-slate-900 tracking-tight">
            Native Android Kotlin &amp; Jetpack Compose Project
          </h1>
          <p className="mt-1 text-sm text-slate-600">
            Browse and copy all {ANDROID_PROJECT_FILES.length} generated Gradle, Room, Ktor CIO SSE, Jsoup/PdfBox, Compose UI, and JUnit4 source files under <code className="font-mono text-slate-800">/android/</code>.
          </p>
        </div>

        <input
          type="search"
          value={search}
          onChange={(e) => setSearch(e.target.value)}
          placeholder="Search Kotlin files or symbols..."
          className="w-full md:w-72 px-3.5 py-2 text-xs border border-slate-300 rounded-lg bg-white text-slate-900"
        />
      </div>

      <div className="flex flex-wrap gap-1.5 p-1 bg-slate-100 rounded-lg border border-slate-200">
        {CATEGORIES.map((cat) => (
          <button
            key={cat}
            type="button"
            onClick={() => setCategory(cat)}
            className={`px-3 py-1.5 text-xs font-medium rounded-md transition-colors whitespace-nowrap shrink-0 ${
              category === cat ? 'bg-white text-slate-900 shadow-xs' : 'text-slate-600 hover:text-slate-900'
            }`}
          >
            {cat}
          </button>
        ))}
      </div>

      <div className="grid grid-cols-1 lg:grid-cols-12 gap-6 items-start">
        <aside className="lg:col-span-4 bg-white border border-slate-200 rounded-xl divide-y divide-slate-100 max-h-[680px] overflow-y-auto">
          {filteredFiles.map((file) => {
            const isSelected = file.path === activeFile.path;
            const fileName = file.path.split('/').pop() ?? file.path;
            return (
              <button
                key={file.path}
                type="button"
                onClick={() => setSelectedPath(file.path)}
                className={`w-full text-left px-4 py-3 flex items-start gap-2.5 transition-colors ${
                  isSelected ? 'bg-teal-50/80 text-teal-900' : 'hover:bg-slate-50 text-slate-800'
                }`}
              >
                <FileCode2 className="w-4 h-4 mt-0.5 shrink-0 text-slate-400" />
                <div className="min-w-0">
                  <div className="text-xs font-semibold font-mono truncate">{fileName}</div>
                  <div className="text-[11px] text-slate-500 truncate">{file.path}</div>
                </div>
              </button>
            );
          })}
        </aside>

        <section className="lg:col-span-8 bg-slate-950 border border-slate-800 rounded-xl overflow-hidden">
          <div className="px-4 py-3 bg-slate-900 border-b border-slate-800 flex items-center justify-between gap-4">
            <div className="min-w-0">
              <div className="text-xs font-mono text-slate-200 truncate">{activeFile.path}</div>
              <div className="text-[11px] text-slate-400">
                {activeFile.category} · {activeFile.content.split('\n').length} lines
              </div>
            </div>
            <button
              type="button"
              onClick={handleCopyFile}
              className="inline-flex items-center gap-1.5 px-3 py-1.5 text-xs font-medium text-slate-100 bg-slate-800 hover:bg-slate-700 rounded-lg transition-colors whitespace-nowrap shrink-0"
            >
              {copied ? <Check className="w-3.5 h-3.5 text-emerald-400" /> : <Copy className="w-3.5 h-3.5" />}
              {copied ? 'Copied' : 'Copy File'}
            </button>
          </div>
          <pre className="p-4 text-xs font-mono text-slate-100 overflow-x-auto max-h-[620px] leading-relaxed">
            {activeFile.content}
          </pre>
        </section>
      </div>
    </div>
  );
}
