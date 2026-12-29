import { useMemo, useState } from 'react';
import { discoverPapers, importPaper } from '../../api/client';
import type { DiscoveryResult } from '../../types';
import {
  ArrowUpRight,
  Check,
  ChevronDown,
  ChevronUp,
  Copy,
  Download,
  ExternalLink,
  FileText,
  Loader2,
  RotateCcw,
  Search,
  X,
} from 'lucide-react';

type DiscoverySource = 'all' | 'arxiv' | 'semantic-scholar' | 'pubmed' | 'dblp';
type SortMode = 'relevance' | 'newest';

const sources: Array<{ key: DiscoverySource; label: string }> = [
  { key: 'all', label: '全部来源' },
  { key: 'arxiv', label: 'arXiv' },
  { key: 'semantic-scholar', label: 'Semantic Scholar' },
  { key: 'pubmed', label: 'PubMed' },
  { key: 'dblp', label: 'DBLP' },
];

const sourceLabel: Record<string, string> = {
  arxiv: 'arXiv',
  'semantic-scholar': 'Semantic Scholar',
  pubmed: 'PubMed',
  dblp: 'DBLP',
};

const quickSearches = [
  {
    domain: 'RAG · 知识增强',
    label: '检索增强生成架构与评估综述',
    query: 'retrieval augmented generation survey',
  },
  {
    domain: 'Reasoning · 推理扩展',
    label: '大模型测试时计算扩展与慢思考推理',
    query: 'large language model test-time scaling reasoning',
  },
  {
    domain: 'Agent · 自主科研',
    label: '面向科学发现的多智能体协作系统',
    query: 'autonomous LLM agents scientific discovery',
  },
  {
    domain: 'GraphRAG · 结构化检索',
    label: '知识图谱与向量混合检索增强',
    query: 'knowledge graph retrieval augmented generation',
  },
  {
    domain: 'Embodied AI · 具身智能',
    label: '视觉-语言-动作模型与机器人控制',
    query: 'vision language action embodied intelligence',
  },
  {
    domain: 'Alignment · 后训练',
    label: '强化学习后训练对齐与奖励建模',
    query: 'reinforcement learning post-training alignment LLM',
  },
];

function formatAuthors(authors: string[]): string {
  if (!authors || authors.length === 0) return '作者未记录';
  if (authors.length <= 3) return authors.join(', ');
  return `${authors.slice(0, 2).join(', ')} et al.`;
}

export function DiscoveryPage() {
  const [query, setQuery] = useState('');
  const [source, setSource] = useState<DiscoverySource>('all');
  const [limit, setLimit] = useState<number>(20);
  const [sortMode, setSortMode] = useState<SortMode>('relevance');
  const [onlyWithPdf, setOnlyWithPdf] = useState(false);
  const [results, setResults] = useState<DiscoveryResult[]>([]);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [hasSearched, setHasSearched] = useState(false);
  const [importingIds, setImportingIds] = useState<Record<string, 'loading' | 'done' | 'error'>>({});
  const [expandedIds, setExpandedIds] = useState<Record<string, boolean>>({});
  const [copiedId, setCopiedId] = useState<string | null>(null);

  const search = async (searchQuery?: string, overrideSource?: DiscoverySource, overrideLimit?: number) => {
    const trimmed = (searchQuery ?? query).trim();
    const targetSource = overrideSource ?? source;
    const targetLimit = overrideLimit ?? limit;
    if (!trimmed || isLoading) return;

    if (searchQuery !== undefined) setQuery(searchQuery);
    if (overrideSource !== undefined) setSource(overrideSource);
    setIsLoading(true);
    setError(null);
    setHasSearched(true);
    try {
      setResults(await discoverPapers({ query: trimmed, source: targetSource, limit: targetLimit }));
    } catch (err) {
      setError(err instanceof Error ? err.message : '检索失败，请检查网络连接或后端状态');
    } finally {
      setIsLoading(false);
    }
  };

  const handleSourceSwitch = (nextSource: DiscoverySource) => {
    setSource(nextSource);
    if (query.trim() && hasSearched) {
      void search(query, nextSource);
    }
  };

  const handleResetLanding = () => {
    setHasSearched(false);
    setResults([]);
    setError(null);
  };

  const handleImportToLibrary = async (paper: DiscoveryResult) => {
    const key = `${paper.source}-${paper.externalId}`;
    const target = paper.pdfUrl || paper.doi || paper.landingUrl;
    if (!target || importingIds[key] === 'loading' || importingIds[key] === 'done') return;

    setImportingIds((prev) => ({ ...prev, [key]: 'loading' }));
    try {
      await importPaper(target);
      setImportingIds((prev) => ({ ...prev, [key]: 'done' }));
    } catch {
      setImportingIds((prev) => ({ ...prev, [key]: 'error' }));
    }
  };

  const handleCopyCitation = async (paper: DiscoveryResult, key: string) => {
    const cite = `${paper.title}${paper.authors?.length ? ` - ${paper.authors.join(', ')}` : ''}${paper.year ? ` (${paper.year})` : ''}${paper.doi ? ` DOI: ${paper.doi}` : ''}`;
    try {
      await navigator.clipboard.writeText(cite);
      setCopiedId(key);
      window.setTimeout(() => setCopiedId((prev) => (prev === key ? null : prev)), 1800);
    } catch {
      // ignore clipboard errors
    }
  };

  const displayedResults = useMemo(() => {
    let list = [...results];
    if (onlyWithPdf) {
      list = list.filter((p) => Boolean(p.pdfUrl));
    }
    if (sortMode === 'newest') {
      list.sort((a, b) => (Number(b.year) || 0) - (Number(a.year) || 0));
    }
    return list;
  }, [results, onlyWithPdf, sortMode]);

  // ── Landing state (before first search): centered spacious Qiewen AI Search studio ──
  if (!hasSearched && !isLoading) {
    return (
      <div className="page-shell">
        <div className="mx-auto flex min-h-full max-w-[1040px] flex-col items-center justify-center py-8">
          <div className="mb-3 inline-flex items-center gap-2 rounded-full border border-[var(--border)] bg-[var(--color-bg-mute)] px-3.5 py-1 text-xs font-semibold text-[var(--color-ink-soft)]">
            <Search size={13} />
            <span>多源实时学术检索引擎</span>
          </div>

          <h1 className="text-center text-[32px] sm:text-[38px] font-extrabold tracking-tight text-[var(--color-ink)]">
            AI 学术文献搜索
          </h1>
          <p className="mt-2.5 mb-8 max-w-[600px] text-center text-[14.5px] leading-relaxed text-[var(--color-ink-mute)]">
            跨 arXiv、Semantic Scholar、PubMed 与 DBLP 聚合检索真实学术论文，支持摘要速览与一键入库精读
          </p>

          {/* Large elevated search card */}
          <div className="w-full max-w-[860px] rounded-[20px] border border-[var(--border)] bg-[var(--surface)] p-4 sm:p-5 shadow-[0_12px_38px_rgba(0,0,0,0.055)] transition focus-within:border-[var(--fg)]">
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center">
              <div className="relative flex flex-1 items-center">
                <Search size={19} className="pointer-events-none absolute left-3.5 text-[var(--color-ink-mute)]" />
                <input
                  value={query}
                  onChange={(event) => setQuery(event.target.value)}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter') void search();
                  }}
                  placeholder="输入研究方向、论文标题或英文学术关键词（例如：retrieval augmented generation）…"
                  className="h-[52px] w-full rounded-[13px] border border-[var(--border)] bg-[var(--color-bg-mute)]/55 pl-11 pr-10 text-[15.5px] text-[var(--color-ink)] placeholder:text-[var(--color-ink-mute)] focus:border-[var(--fg)] focus:bg-[var(--surface)] focus:outline-none"
                />
                {query && (
                  <button
                    type="button"
                    onClick={() => setQuery('')}
                    className="absolute right-3 rounded-full p-1 text-[var(--color-ink-mute)] hover:bg-[var(--color-bg-mute)] hover:text-[var(--color-ink)]"
                    aria-label="清空搜索词"
                  >
                    <X size={15} />
                  </button>
                )}
              </div>

              <button
                type="button"
                onClick={() => void search()}
                disabled={!query.trim()}
                className="primary-button h-[52px] px-7 text-[15px]"
              >
                <Search size={17} />
                <span className="button-label">搜索论文</span>
              </button>
            </div>

            {/* Source pills + recall limit */}
            <div className="mt-4 flex flex-wrap items-center justify-between gap-3 border-t border-[var(--border-soft)] pt-3.5">
              <div className="flex flex-wrap items-center gap-2">
                <span className="text-xs font-semibold text-[var(--color-ink-mute)]">数据源：</span>
                {sources.map((item) => {
                  const active = source === item.key;
                  return (
                    <button
                      key={item.key}
                      type="button"
                      onClick={() => setSource(item.key)}
                      className={`rounded-full px-3.5 py-1.5 text-xs font-semibold transition ${
                        active
                          ? 'bg-[var(--fg)] text-[var(--accent-on)] shadow-xs'
                          : 'bg-[var(--color-bg-mute)] text-[var(--color-ink-soft)] hover:text-[var(--color-ink)]'
                      }`}
                    >
                      {item.label}
                    </button>
                  );
                })}
              </div>

              <div className="flex items-center gap-2 text-xs text-[var(--color-ink-mute)]">
                <span>单次召回：</span>
                {[10, 20, 30].map((n) => (
                  <button
                    key={n}
                    type="button"
                    onClick={() => setLimit(n)}
                    className={`rounded-md px-2 py-1 font-semibold transition ${
                      limit === n
                        ? 'bg-[var(--color-bg-mute)] text-[var(--color-ink)] ring-1 ring-[var(--border)]'
                        : 'hover:text-[var(--color-ink)]'
                    }`}
                  >
                    {n} 篇
                  </button>
                ))}
              </div>
            </div>
          </div>

          {/* Curated exploration topics grid */}
          <div className="mt-11 w-full max-w-[1000px]">
            <div className="mb-3.5 flex items-center justify-between px-1">
              <span className="text-[14px] font-bold text-[var(--color-ink)]">热门前沿检索方向</span>
              <span className="text-xs text-[var(--color-ink-mute)]">点击任意主题立即检索多源论文</span>
            </div>

            <div className="grid gap-3.5 sm:grid-cols-2 lg:grid-cols-3">
              {quickSearches.map((item) => (
                <button
                  key={item.label}
                  type="button"
                  onClick={() => void search(item.query)}
                  className="group flex flex-col justify-between rounded-[15px] border border-[var(--border)] bg-[var(--surface)] p-4.5 text-left shadow-2xs transition hover:-translate-y-0.5 hover:border-[var(--color-border-strong)] hover:shadow-[var(--shadow-sm)]"
                >
                  <div>
                    <div className="mb-2.5 flex items-center justify-between gap-2">
                      <span className="rounded-md border border-[var(--border)] bg-[var(--color-bg-mute)] px-2 py-0.5 text-[11px] font-semibold text-[var(--color-ink-soft)]">
                        {item.domain}
                      </span>
                      <ArrowUpRight
                        size={15}
                        className="shrink-0 text-[var(--color-ink-mute)] transition group-hover:translate-x-0.5 group-hover:-translate-y-0.5 group-hover:text-[var(--color-ink)]"
                      />
                    </div>
                    <p className="text-[14.5px] font-bold leading-snug text-[var(--color-ink)]">
                      {item.label}
                    </p>
                  </div>
                  <p className="mt-3 truncate font-mono text-[11.5px] text-[var(--color-ink-mute)]">
                    {item.query}
                  </p>
                </button>
              ))}
            </div>
          </div>
        </div>
      </div>
    );
  }

  // ── Results Workspace (Qiewen Feed Style) ──
  return (
    <div className="page-shell">
      <div className="page-content-feed">
        {/* Top search & filter workbench */}
        <header className="mb-6 rounded-[18px] border border-[var(--border)] bg-[var(--surface)] p-4 shadow-[var(--shadow-sm)]">
          <div className="flex flex-col gap-3 sm:flex-row sm:items-center">
            <div className="relative flex flex-1 items-center">
              <Search size={17} className="pointer-events-none absolute left-3.5 text-[var(--color-ink-mute)]" />
              <input
                value={query}
                onChange={(event) => setQuery(event.target.value)}
                onKeyDown={(event) => {
                  if (event.key === 'Enter') void search();
                }}
                placeholder="输入关键词重新检索论文…"
                className="h-[46px] w-full rounded-[12px] border border-[var(--border)] bg-[var(--color-bg-mute)]/50 pl-10 pr-9 text-[14.5px] text-[var(--color-ink)] placeholder:text-[var(--color-ink-mute)] focus:border-[var(--fg)] focus:bg-[var(--surface)] focus:outline-none"
              />
              {query && (
                <button
                  type="button"
                  onClick={() => setQuery('')}
                  className="absolute right-3 rounded-full p-0.5 text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]"
                  aria-label="清空搜索词"
                >
                  <X size={14} />
                </button>
              )}
            </div>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => void search()}
                disabled={!query.trim() || isLoading}
                className="primary-button h-[46px] px-6"
              >
                {isLoading ? <Loader2 size={16} className="animate-spin" /> : <Search size={16} />}
                <span className="button-label">搜索</span>
              </button>
              <button
                type="button"
                onClick={handleResetLanding}
                className="icon-button h-[46px] w-[46px]"
                title="返回搜索引导页"
                aria-label="返回搜索引导页"
              >
                <RotateCcw size={16} />
              </button>
            </div>
          </div>

          {/* Filter & sort bar */}
          <div className="mt-3.5 flex flex-wrap items-center justify-between gap-3 border-t border-[var(--border-soft)] pt-3">
            <div className="flex flex-wrap items-center gap-1.5">
              {sources.map((item) => {
                const active = source === item.key;
                return (
                  <button
                    key={item.key}
                    type="button"
                    onClick={() => handleSourceSwitch(item.key)}
                    className={`rounded-full px-3.5 py-1.5 text-xs font-semibold transition ${
                      active
                        ? 'bg-[var(--fg)] text-[var(--accent-on)]'
                        : 'bg-[var(--color-bg-mute)] text-[var(--color-ink-soft)] hover:text-[var(--color-ink)]'
                    }`}
                  >
                    {item.label}
                  </button>
                );
              })}
            </div>

            <div className="flex flex-wrap items-center gap-2 text-xs">
              <button
                type="button"
                onClick={() => setOnlyWithPdf((prev) => !prev)}
                className={`rounded-full border px-3 py-1.5 font-semibold transition ${
                  onlyWithPdf
                    ? 'border-[var(--fg)] bg-[var(--fg)] text-[var(--accent-on)]'
                    : 'border-[var(--border)] bg-[var(--surface)] text-[var(--color-ink-soft)] hover:text-[var(--color-ink)]'
                }`}
              >
                仅看含 PDF
              </button>

              <div className="inline-flex items-center rounded-full border border-[var(--border)] bg-[var(--color-bg-mute)] p-0.5">
                <button
                  type="button"
                  onClick={() => setSortMode('relevance')}
                  className={`rounded-full px-2.5 py-1 font-semibold transition ${
                    sortMode === 'relevance'
                      ? 'bg-[var(--surface)] text-[var(--color-ink)] shadow-2xs'
                      : 'text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]'
                  }`}
                >
                  相关度
                </button>
                <button
                  type="button"
                  onClick={() => setSortMode('newest')}
                  className={`rounded-full px-2.5 py-1 font-semibold transition ${
                    sortMode === 'newest'
                      ? 'bg-[var(--surface)] text-[var(--color-ink)] shadow-2xs'
                      : 'text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]'
                  }`}
                >
                  最新年份
                </button>
              </div>

              {!isLoading && (
                <span className="ml-1 font-medium text-[var(--color-ink-mute)]">
                  共 <strong className="text-[var(--color-ink)]">{displayedResults.length}</strong> 篇
                </span>
              )}
            </div>
          </div>
        </header>

        {error && (
          <div className="surface-solid mb-5 p-4 text-sm font-semibold text-red-600">
            {error}
            <button onClick={() => void search()} className="ml-3 underline">
              重试
            </button>
          </div>
        )}

        {isLoading && (
          <div className="qiewen-feed-list">
            {Array.from({ length: 4 }).map((_, i) => (
              <div key={i} className="qiewen-paper-card">
                <div className="qiewen-paper-main space-y-3.5">
                  <div className="skeleton h-6 w-4/5" />
                  <div className="skeleton h-4 w-2/5" />
                  <div className="skeleton h-4 w-full" />
                  <div className="skeleton h-4 w-11/12" />
                  <div className="skeleton h-4 w-3/4" />
                  <div className="skeleton h-8 w-56 mt-2" />
                </div>
                <div className="qiewen-paper-thumb skeleton" />
              </div>
            ))}
          </div>
        )}

        {!isLoading && displayedResults.length === 0 && !error && (
          <div className="surface flex flex-col items-center gap-3 py-20 text-[var(--color-ink-mute)]">
            <FileText size={44} strokeWidth={1.2} />
            <p className="text-base font-bold text-[var(--color-ink)]">
              {onlyWithPdf && results.length > 0 ? '当前结果中没有直接提供开放 PDF 的条目' : '没有检索到相关论文'}
            </p>
            <p className="text-sm">
              {onlyWithPdf && results.length > 0
                ? '可关闭「仅看含 PDF」查看全部学术元数据记录。'
                : '建议尝试英文学术关键词或切换其他数据源再试。'}
            </p>
          </div>
        )}

        {/* Qiewen-style horizontal paper feed */}
        {!isLoading && displayedResults.length > 0 && (
          <div className="qiewen-feed-list">
            {displayedResults.map((paper) => {
              const key = `${paper.source}-${paper.externalId}`;
              const importState = importingIds[key];
              const canImport = Boolean(paper.pdfUrl || paper.doi || paper.landingUrl);
              const badge = sourceLabel[paper.source] ?? paper.source;
              const isExpanded = Boolean(expandedIds[key]);
              const abstractText = paper.abstractText || '该条目暂未提供公开摘要，可点击下方链接查看原文详情。';
              const hasLongAbstract = abstractText.length > 240;

              return (
                <article key={key} className="qiewen-paper-card">
                  <div className="qiewen-paper-main">
                    <h2 className="qiewen-paper-title">
                      {paper.landingUrl ? (
                        <a
                          href={paper.landingUrl}
                          target="_blank"
                          rel="noreferrer"
                          className="hover:underline decoration-1 underline-offset-4"
                        >
                          {paper.title}
                        </a>
                      ) : (
                        paper.title
                      )}
                    </h2>

                    <div className="qiewen-paper-meta">
                      {paper.year && <span className="font-semibold tabular-nums">{paper.year}</span>}
                      <span>{formatAuthors(paper.authors)}</span>
                      <span className="qiewen-source-badge">{badge}</span>
                      {paper.pdfUrl && (
                        <span className="rounded-md border border-[var(--border)] px-2 py-0.5 text-[11px] font-semibold text-[var(--color-ink-soft)]">
                          PDF 可直读
                        </span>
                      )}
                      {paper.doi && (
                        <span className="truncate max-w-[260px] font-mono text-[11.5px]">
                          DOI: {paper.doi}
                        </span>
                      )}
                    </div>

                    <p className={`qiewen-paper-summary ${isExpanded ? 'qiewen-paper-summary-expanded' : ''}`}>
                      {abstractText}
                    </p>

                    {hasLongAbstract && (
                      <button
                        type="button"
                        onClick={() => setExpandedIds((prev) => ({ ...prev, [key]: !prev[key] }))}
                        className="mt-1.5 inline-flex w-fit items-center gap-1 text-xs font-semibold text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]"
                      >
                        {isExpanded ? (
                          <>
                            收起摘要 <ChevronUp size={13} />
                          </>
                        ) : (
                          <>
                            展开全文摘要 <ChevronDown size={13} />
                          </>
                        )}
                      </button>
                    )}

                    <div className="mt-4 flex flex-wrap items-center gap-2.5 pt-1">
                      {canImport && (
                        <button
                          type="button"
                          onClick={() => void handleImportToLibrary(paper)}
                          disabled={importState === 'loading' || importState === 'done'}
                          className={`inline-flex min-h-[34px] items-center gap-1.5 rounded-full border px-4 text-xs font-semibold transition ${
                            importState === 'done'
                              ? 'border-[var(--border)] bg-[var(--color-bg-mute)] text-[var(--color-ink)]'
                              : 'border-[var(--fg)] bg-[var(--fg)] text-[var(--accent-on)] hover:opacity-90'
                          }`}
                        >
                          {importState === 'loading' ? (
                            <>
                              <Loader2 size={12.5} className="animate-spin" />
                              导入中…
                            </>
                          ) : importState === 'done' ? (
                            <>
                              <Check size={12.5} />
                              已入文献库
                            </>
                          ) : (
                            <>
                              <Download size={12.5} />
                              {importState === 'error' ? '重试入库' : '导入文献库'}
                            </>
                          )}
                        </button>
                      )}

                      {paper.pdfUrl && (
                        <a
                          href={paper.pdfUrl}
                          target="_blank"
                          rel="noreferrer"
                          className="inline-flex min-h-[34px] items-center gap-1.5 rounded-full border border-[var(--border)] bg-[var(--surface)] px-4 text-xs font-semibold text-[var(--color-ink)] transition hover:border-[var(--color-border-strong)] hover:bg-[var(--color-bg-mute)]"
                        >
                          <FileText size={12.5} />
                          PDF 全文
                        </a>
                      )}

                      {paper.landingUrl && (
                        <a
                          href={paper.landingUrl}
                          target="_blank"
                          rel="noreferrer"
                          className="inline-flex min-h-[34px] items-center gap-1.5 rounded-full border border-[var(--border)] bg-[var(--surface)] px-4 text-xs font-semibold text-[var(--color-ink-soft)] transition hover:border-[var(--color-border-strong)] hover:text-[var(--color-ink)]"
                        >
                          <ExternalLink size={12.5} />
                          原文主页
                        </a>
                      )}

                      <button
                        type="button"
                        onClick={() => void handleCopyCitation(paper, key)}
                        className="inline-flex min-h-[34px] items-center gap-1.5 rounded-full border border-[var(--border)] bg-[var(--surface)] px-3.5 text-xs font-semibold text-[var(--color-ink-mute)] transition hover:border-[var(--color-border-strong)] hover:text-[var(--color-ink)]"
                        title="复制基础引用信息"
                      >
                        {copiedId === key ? <Check size={12.5} /> : <Copy size={12.5} />}
                        {copiedId === key ? '已复制' : '引用'}
                      </button>
                    </div>
                  </div>

                  {/* Right-side Qiewen monochrome paper sheet preview */}
                  <div className="qiewen-paper-thumb" aria-hidden="true">
                    <div>
                      <div className="qiewen-thumb-header">
                        <div className="flex items-center justify-between text-[6.5px] font-mono uppercase tracking-wider text-[var(--color-ink-mute)]">
                          <span className="truncate">{badge}</span>
                          {paper.year && <span>{paper.year}</span>}
                        </div>
                        <div className="qiewen-thumb-title mt-1.5">{paper.title}</div>
                      </div>
                      <div className="mb-1.5 rounded-[3px] bg-[var(--color-bg-mute)] px-1.5 py-1">
                        <div className="qiewen-thumb-line w-full mb-0.5" />
                        <div className="qiewen-thumb-line w-4/5" />
                      </div>
                      <div className="qiewen-thumb-cols">
                        <div className="qiewen-thumb-lines">
                          <div className="qiewen-thumb-line w-full" />
                          <div className="qiewen-thumb-line w-11/12" />
                          <div className="qiewen-thumb-line w-full" />
                          <div className="qiewen-thumb-line w-4/5" />
                          <div className="qiewen-thumb-line w-full mt-1" />
                          <div className="qiewen-thumb-line w-10/12" />
                        </div>
                        <div className="qiewen-thumb-lines">
                          <div className="qiewen-thumb-line w-11/12" />
                          <div className="qiewen-thumb-line w-full" />
                          <div className="mt-0.5 h-7 w-full rounded-[3px] border border-[var(--border)] bg-[var(--color-bg-mute)]" />
                          <div className="qiewen-thumb-line w-full mt-1" />
                          <div className="qiewen-thumb-line w-2/3" />
                        </div>
                      </div>
                    </div>
                    <div className="mt-2 flex items-center justify-between border-t border-[var(--border-soft)] pt-1 text-[6.5px] font-mono text-[var(--color-ink-mute)]">
                      <span>SCHOLAR</span>
                      <span>{paper.pdfUrl ? 'PDF' : 'META'}</span>
                    </div>
                  </div>
                </article>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
