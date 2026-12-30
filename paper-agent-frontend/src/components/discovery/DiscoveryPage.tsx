import { useMemo, useState } from 'react';
import { discoverPapersWithMeta, importPaper } from '../../api/client';
import type { DiscoveryLang, DiscoveryResult, DiscoverySource } from '../../types';
import {
  ArrowUpRight,
  BookOpen,
  Check,
  ChevronDown,
  ChevronUp,
  Copy,
  Download,
  ExternalLink,
  FileText,
  Languages,
  Layers,
  Loader2,
  Quote,
  RotateCcw,
  Search,
  Unlock,
  X,
} from 'lucide-react';

type SortMode = 'relevance' | 'citations' | 'newest';

const sources: Array<{ key: DiscoverySource; label: string; desc: string }> = [
  { key: 'all', label: '五源聚合', desc: 'OpenAlex + S2 + arXiv + PubMed + Unpaywall' },
  { key: 'openalex', label: 'OpenAlex', desc: '2.6 亿+ 全学科学术图谱（含海量中文期刊）' },
  { key: 'semantic-scholar', label: 'Semantic Scholar', desc: 'AI / 计算机高影响力引文图谱' },
  { key: 'arxiv', label: 'arXiv', desc: '前沿英文预印本 · 100% 直链 PDF' },
  { key: 'pubmed', label: 'PubMed', desc: '生物医学权威库（支持中英文医学核心期刊）' },
  { key: 'unpaywall', label: 'Unpaywall OA', desc: '5000 万+ 开放获取全文库' },
];

const langOptions: Array<{ key: DiscoveryLang; label: string; tip: string }> = [
  { key: 'all', label: '中英双语', tip: '同时召回中文核心学术期刊与国际英文文献' },
  { key: 'zh', label: '仅中文文献', tip: '仅检索中文期刊、会议与医学核心文献' },
  { key: 'en', label: '仅英文文献', tip: '仅检索国际英文期刊与预印本文献（中文输入自动译检）' },
];

const sourceLabel: Record<string, string> = {
  openalex: 'OpenAlex',
  OpenAlex: 'OpenAlex',
  'semantic-scholar': 'Semantic Scholar',
  'Semantic Scholar': 'Semantic Scholar',
  arxiv: 'arXiv',
  arXiv: 'arXiv',
  pubmed: 'PubMed',
  PubMed: 'PubMed',
  unpaywall: 'Unpaywall',
  Unpaywall: 'Unpaywall',
};

const quickSearches: Array<{ domain: string; label: string; query: string; presetLang?: DiscoveryLang }> = [
  {
    domain: 'RAG · 英文综述',
    label: '检索增强生成架构与评估前沿综述',
    query: 'retrieval augmented generation survey',
    presetLang: 'en',
  },
  {
    domain: '中文文献 · 医学 AI',
    label: '深度学习在医学影像辅助诊断中的研究',
    query: '深度学习 医学影像 诊断',
    presetLang: 'zh',
  },
  {
    domain: '中英双语 · 大模型推理',
    label: '大语言模型强化学习对齐与慢思考推理',
    query: '大语言模型 强化学习 推理',
    presetLang: 'all',
  },
  {
    domain: 'Agent · 自主科研',
    label: '面向科学发现的多智能体协作系统',
    query: 'autonomous LLM agents scientific discovery',
    presetLang: 'en',
  },
  {
    domain: '中文文献 · 知识图谱',
    label: '基于大模型的知识图谱构建与问答方法',
    query: '大模型 知识图谱 问答',
    presetLang: 'zh',
  },
  {
    domain: 'Embodied AI · 具身智能',
    label: '视觉-语言-动作模型与机器人控制',
    query: 'vision language action embodied intelligence',
    presetLang: 'en',
  },
];

const CJK_REGEX = /[\u4e00-\u9fff]/;

function isChinesePaper(paper: DiscoveryResult): boolean {
  if (CJK_REGEX.test(paper.title || '') || CJK_REGEX.test(paper.venue || '')) {
    return true;
  }
  if (paper.source === 'PubMed' && (paper.title || '').trim().startsWith('[')) {
    return true;
  }
  return false;
}

function formatAuthors(authors: string[]): string {
  if (!authors || authors.length === 0) return '作者未记录';
  if (authors.length <= 3) return authors.join(', ');
  return `${authors.slice(0, 2).join(', ')} et al.`;
}

function formatCitations(count?: number | null): string | null {
  if (count == null || count < 0) return null;
  if (count >= 10_000) return `${(count / 1000).toFixed(1)}k`;
  return count.toLocaleString('en-US');
}

export function DiscoveryPage() {
  const [query, setQuery] = useState('');
  const [source, setSource] = useState<DiscoverySource>('all');
  const [lang, setLang] = useState<DiscoveryLang>('all');
  const [limit, setLimit] = useState<number>(20);
  const [sortMode, setSortMode] = useState<SortMode>('relevance');
  const [onlyWithPdf, setOnlyWithPdf] = useState(false);
  const [results, setResults] = useState<DiscoveryResult[]>([]);
  const [translatedQuery, setTranslatedQuery] = useState<string | null>(null);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [hasSearched, setHasSearched] = useState(false);
  const [importingIds, setImportingIds] = useState<Record<string, 'loading' | 'done' | 'error'>>({});
  const [importErrors, setImportErrors] = useState<Record<string, string>>({});
  const [expandedIds, setExpandedIds] = useState<Record<string, boolean>>({});
  const [copiedId, setCopiedId] = useState<string | null>(null);

  const search = async (
    searchQuery?: string,
    overrideSource?: DiscoverySource,
    overrideLimit?: number,
    overrideLang?: DiscoveryLang
  ) => {
    const trimmed = (searchQuery ?? query).trim();
    const targetSource = overrideSource ?? source;
    const targetLimit = overrideLimit ?? limit;
    const targetLang = overrideLang ?? lang;
    if (!trimmed || isLoading) return;

    if (searchQuery !== undefined) setQuery(searchQuery);
    if (overrideSource !== undefined) setSource(overrideSource);
    if (overrideLang !== undefined) setLang(overrideLang);
    setIsLoading(true);
    setError(null);
    setHasSearched(true);
    try {
      const resp = await discoverPapersWithMeta({
        query: trimmed,
        source: targetSource,
        limit: targetLimit,
        lang: targetLang,
      });
      setResults(resp.results);
      setTranslatedQuery(resp.translatedQuery);
    } catch (err) {
      setError(err instanceof Error ? err.message : '检索失败，请检查网络连接或后端状态');
    } finally {
      setIsLoading(false);
    }
  };

  const handleSourceSwitch = (nextSource: DiscoverySource) => {
    setSource(nextSource);
    if (query.trim() && hasSearched) {
      void search(query, nextSource, limit, lang);
    }
  };

  const handleLangSwitch = (nextLang: DiscoveryLang) => {
    setLang(nextLang);
    if (query.trim() && hasSearched) {
      void search(query, source, limit, nextLang);
    }
  };

  const handleLimitSwitch = (nextLimit: number) => {
    setLimit(nextLimit);
    if (query.trim() && hasSearched) {
      void search(query, source, nextLimit, lang);
    }
  };

  const handleResetLanding = () => {
    setHasSearched(false);
    setResults([]);
    setTranslatedQuery(null);
    setError(null);
  };

  const handleImportToLibrary = async (paper: DiscoveryResult) => {
    const key = `${paper.source}-${paper.externalId}`;
    const target = paper.pdfUrl || paper.doi || paper.landingUrl;
    if (!target || importingIds[key] === 'loading' || importingIds[key] === 'done') return;

    setImportingIds((prev) => ({ ...prev, [key]: 'loading' }));
    setImportErrors((prev) => {
      const next = { ...prev };
      delete next[key];
      return next;
    });

    try {
      await importPaper({
        urlOrDoi: target,
        pdfUrl: paper.pdfUrl,
        title: paper.title,
        authors: paper.authors,
        year: paper.year,
        doi: paper.doi,
        landingUrl: paper.landingUrl,
        abstractText: paper.abstractText,
      });
      setImportingIds((prev) => ({ ...prev, [key]: 'done' }));
    } catch (err) {
      setImportingIds((prev) => ({ ...prev, [key]: 'error' }));
      setImportErrors((prev) => ({
        ...prev,
        [key]: err instanceof Error ? err.message : '未能获取直链 PDF，请打开原文主页下载后上传',
      }));
    }
  };

  const handleCopyCitation = async (paper: DiscoveryResult, key: string) => {
    const venueSegment = paper.venue ? `. ${paper.venue}` : '';
    const cite = `${paper.title}${paper.authors?.length ? ` - ${paper.authors.join(', ')}` : ''}${venueSegment}${paper.year ? ` (${paper.year})` : ''}${paper.doi ? ` DOI: ${paper.doi}` : ''}`;
    try {
      await navigator.clipboard.writeText(cite);
      setCopiedId(key);
      window.setTimeout(() => setCopiedId((prev) => (prev === key ? null : prev)), 1800);
    } catch {
      // ignore clipboard errors
    }
  };

  const oaPdfCount = useMemo(() => results.filter((p) => Boolean(p.pdfUrl)).length, [results]);

  const displayedResults = useMemo(() => {
    let list = [...results];
    if (onlyWithPdf) {
      list = list.filter((p) => Boolean(p.pdfUrl));
    }
    if (sortMode === 'citations') {
      list.sort((a, b) => (b.citationCount ?? -1) - (a.citationCount ?? -1));
    } else if (sortMode === 'newest') {
      list.sort((a, b) => (Number(b.year) || 0) - (Number(a.year) || 0));
    }
    return list;
  }, [results, onlyWithPdf, sortMode]);

  // ── Landing state (before first search): centered spacious Qiewen AI Search studio ──
  if (!hasSearched && !isLoading) {
    return (
      <div className="page-shell">
        <div className="mx-auto flex min-h-full max-w-[1060px] flex-col items-center justify-center py-8">
          <div className="mb-3 inline-flex items-center gap-2 rounded-full border border-[var(--border)] bg-[var(--color-bg-mute)] px-3.5 py-1 text-xs font-semibold text-[var(--color-ink-soft)]">
            <Layers size={13} />
            <span>OpenAlex · Semantic Scholar · arXiv · PubMed · Unpaywall 五源中英聚合</span>
          </div>

          <h1 className="text-center text-[32px] sm:text-[38px] font-extrabold tracking-tight text-[var(--color-ink)]">
            全学科学术文献搜索
          </h1>
          <p className="mt-2.5 mb-8 max-w-[700px] text-center text-[14.5px] leading-relaxed text-[var(--color-ink-mute)]">
            自由切换「中英双语 / 仅中文文献 / 仅英文文献」，并行检索 2.6 亿+ 全球文献并联动 Unpaywall 解锁 OA 全文 PDF
          </p>

          {/* Large elevated search card */}
          <div className="w-full max-w-[920px] rounded-[20px] border border-[var(--border)] bg-[var(--surface)] p-4 sm:p-5 shadow-[0_12px_38px_rgba(0,0,0,0.055)] transition focus-within:border-[var(--fg)]">
            <div className="flex flex-col gap-3 sm:flex-row sm:items-center">
              <div className="relative flex flex-1 items-center">
                <Search size={19} className="pointer-events-none absolute left-3.5 text-[var(--color-ink-mute)]" />
                <input
                  value={query}
                  onChange={(event) => setQuery(event.target.value)}
                  onKeyDown={(event) => {
                    if (event.key === 'Enter') void search();
                  }}
                  placeholder={
                    lang === 'zh'
                      ? '输入中文科研方向、论文标题或关键词（例如：深度学习 医学影像 诊断）…'
                      : '输入中文或英文科研课题、论文标题、arXiv 编号或 DOI（如：具身智能机器人 / 10.1038/...）…'
                  }
                  className="h-[52px] w-full rounded-[13px] border border-[var(--border)] bg-[var(--color-bg-mute)]/55 pl-11 pr-10 text-[15px] text-[var(--color-ink)] placeholder:text-[var(--color-ink-mute)] focus:border-[var(--fg)] focus:bg-[var(--surface)] focus:outline-none"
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

            {/* Source pills + Language Switcher + Recall limit */}
            <div className="mt-4 space-y-3 border-t border-[var(--border-soft)] pt-3.5">
              <div className="flex flex-wrap items-center gap-1.5">
                <span className="mr-0.5 text-xs font-semibold text-[var(--color-ink-mute)]">检索引擎：</span>
                {sources.map((item) => {
                  const active = source === item.key;
                  return (
                    <button
                      key={item.key}
                      type="button"
                      onClick={() => setSource(item.key)}
                      title={item.desc}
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

              <div className="flex flex-wrap items-center justify-between gap-3">
                <div className="flex flex-wrap items-center gap-2">
                  <span className="inline-flex items-center gap-1 text-xs font-semibold text-[var(--color-ink-mute)]">
                    <Languages size={13} />
                    <span>文献语言：</span>
                  </span>
                  <div className="inline-flex items-center rounded-full border border-[var(--border)] bg-[var(--color-bg-mute)] p-0.5">
                    {langOptions.map((opt) => {
                      const active = lang === opt.key;
                      return (
                        <button
                          key={opt.key}
                          type="button"
                          onClick={() => setLang(opt.key)}
                          title={opt.tip}
                          className={`rounded-full px-3 py-1 text-xs font-semibold transition ${
                            active
                              ? 'bg-[var(--fg)] text-[var(--accent-on)] shadow-2xs'
                              : 'text-[var(--color-ink-soft)] hover:text-[var(--color-ink)]'
                          }`}
                        >
                          {opt.label}
                        </button>
                      );
                    })}
                  </div>
                </div>

                <div className="flex items-center gap-1.5 text-xs text-[var(--color-ink-mute)]">
                  <span>召回上限：</span>
                  {[15, 25, 40].map((n) => (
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
          </div>

          {/* Curated exploration topics grid */}
          <div className="mt-10 w-full max-w-[1000px]">
            <div className="mb-3.5 flex items-center justify-between px-1">
              <span className="text-[14px] font-bold text-[var(--color-ink)]">中英跨学科热门检索方向</span>
              <span className="text-xs text-[var(--color-ink-mute)]">点击任意卡片按对应语言模式立即发起检索</span>
            </div>

            <div className="grid gap-3.5 sm:grid-cols-2 lg:grid-cols-3">
              {quickSearches.map((item) => (
                <button
                  key={item.label}
                  type="button"
                  onClick={() => void search(item.query, source, limit, item.presetLang ?? lang)}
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
                placeholder="输入中文或英文关键词、论文标题或 DOI 号重新检索…"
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

          {translatedQuery && lang !== 'zh' && !isLoading && (
            <div className="mt-3 flex flex-wrap items-center justify-between gap-2 rounded-[11px] border border-[var(--border)] bg-[var(--color-bg-mute)]/70 px-3 py-2 text-xs">
              <div className="flex min-w-0 items-center gap-2 text-[var(--color-ink-soft)]">
                <Languages size={13.5} className="shrink-0 text-[var(--color-ink)]" />
                <span className="shrink-0">
                  {lang === 'all' ? '双语检索已生效（中文原词 + 英文学术词）：' : '英文文献译检词：'}
                </span>
                <code className="truncate rounded bg-[var(--surface)] px-2 py-0.5 font-mono text-[11.5px] font-semibold text-[var(--color-ink)] ring-1 ring-[var(--border)]">
                  {translatedQuery}
                </code>
              </div>
              <button
                type="button"
                onClick={() => setQuery(translatedQuery)}
                className="shrink-0 font-semibold text-[var(--color-ink)] underline decoration-1 underline-offset-3 hover:opacity-80"
              >
                填入搜索框微调
              </button>
            </div>
          )}

          {/* Row 1: Source Pills */}
          <div className="mt-3.5 flex flex-wrap items-center gap-1.5 border-t border-[var(--border-soft)] pt-3">
            {sources.map((item) => {
              const active = source === item.key;
              return (
                <button
                  key={item.key}
                  type="button"
                  onClick={() => handleSourceSwitch(item.key)}
                  title={item.desc}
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

          {/* Row 2: Language Selector + OA Filter + Sort Mode */}
          <div className="mt-2.5 flex flex-wrap items-center justify-between gap-2.5 border-t border-[var(--border-soft)]/70 pt-2.5 text-xs">
            <div className="flex flex-wrap items-center gap-1.5">
              <span className="inline-flex items-center gap-1 font-semibold text-[var(--color-ink-mute)]">
                <Languages size={13} />
                <span>语言：</span>
              </span>
              <div className="inline-flex items-center rounded-full border border-[var(--border)] bg-[var(--color-bg-mute)] p-0.5">
                {langOptions.map((opt) => {
                  const active = lang === opt.key;
                  return (
                    <button
                      key={opt.key}
                      type="button"
                      onClick={() => handleLangSwitch(opt.key)}
                      title={opt.tip}
                      className={`rounded-full px-2.5 py-1 font-semibold transition ${
                        active
                          ? 'bg-[var(--fg)] text-[var(--accent-on)] shadow-2xs'
                          : 'text-[var(--color-ink-soft)] hover:text-[var(--color-ink)]'
                      }`}
                    >
                      {opt.label}
                    </button>
                  );
                })}
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-2">
              <button
                type="button"
                onClick={() => setOnlyWithPdf((prev) => !prev)}
                className={`inline-flex items-center gap-1 rounded-full border px-3 py-1 font-semibold transition ${
                  onlyWithPdf
                    ? 'border-[var(--fg)] bg-[var(--fg)] text-[var(--accent-on)]'
                    : 'border-[var(--border)] bg-[var(--surface)] text-[var(--color-ink-soft)] hover:text-[var(--color-ink)]'
                }`}
              >
                <Unlock size={11.5} />
                <span>开放 PDF ({oaPdfCount})</span>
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
                  综合相关
                </button>
                <button
                  type="button"
                  onClick={() => setSortMode('citations')}
                  className={`rounded-full px-2.5 py-1 font-semibold transition ${
                    sortMode === 'citations'
                      ? 'bg-[var(--surface)] text-[var(--color-ink)] shadow-2xs'
                      : 'text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]'
                  }`}
                >
                  高被引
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
                  最新发表
                </button>
              </div>

              <div className="hidden md:inline-flex items-center gap-1 text-[11.5px] text-[var(--color-ink-mute)]">
                {[15, 25, 40].map((n) => (
                  <button
                    key={n}
                    type="button"
                    onClick={() => handleLimitSwitch(n)}
                    className={`rounded px-1.5 py-0.5 font-semibold transition ${
                      limit === n
                        ? 'bg-[var(--color-bg-mute)] text-[var(--color-ink)] ring-1 ring-[var(--border)]'
                        : 'hover:text-[var(--color-ink)]'
                    }`}
                  >
                    {n}
                  </button>
                ))}
              </div>

              {!isLoading && (
                <span className="ml-0.5 font-medium text-[var(--color-ink-mute)]">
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
              {lang === 'zh' && source === 'arxiv'
                ? 'arXiv 预印本库仅收录英文稿件，不包含中文论文'
                : onlyWithPdf && results.length > 0
                  ? '当前结果中没有开放获取（Open Access）直链 PDF'
                  : '没有检索到符合当前筛选条件的学术文献'}
            </p>
            <p className="text-sm">
              {lang === 'zh' && source === 'arxiv'
                ? '检索中文文献请切换至「五源聚合」或「OpenAlex」，或将语言切换为「中英双语 / 仅英文文献」。'
                : onlyWithPdf && results.length > 0
                  ? '可关闭「开放 PDF」查看全部学术元数据与原文主页链接。'
                  : '建议尝试调整关键词、切换文献语言筛选或选择「五源聚合」。'}
            </p>
            {lang === 'zh' && source === 'arxiv' && (
              <button
                type="button"
                onClick={() => handleSourceSwitch('all')}
                className="primary-button mt-2 px-5 py-2 text-xs"
              >
                <span className="button-label">切换至「五源聚合」检索中文文献</span>
              </button>
            )}
          </div>
        )}

        {/* Qiewen-style horizontal paper feed */}
        {!isLoading && displayedResults.length > 0 && (
          <div className="qiewen-feed-list">
            {displayedResults.map((paper) => {
              const key = `${paper.source}-${paper.externalId}`;
              const importState = importingIds[key];
              const importErr = importErrors[key];
              const canImport = Boolean(paper.pdfUrl || paper.doi);
              const matched =
                paper.matchedSources && paper.matchedSources.length > 0
                  ? paper.matchedSources
                  : [sourceLabel[paper.source] ?? paper.source];
              const primaryBadge = sourceLabel[matched[0]] ?? matched[0];
              const formattedCites = formatCitations(paper.citationCount);
              const zhPaper = isChinesePaper(paper);
              const isExpanded = Boolean(expandedIds[key]);
              const abstractText =
                paper.abstractText || '该文献暂未公开完整文本摘要，可点击下方「原文主页」或「PDF 全文」查看详情。';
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
                      <span className="rounded border border-[var(--border)] bg-[var(--color-bg-mute)] px-1.5 py-0.5 text-[10.5px] font-bold text-[var(--color-ink)]">
                        {zhPaper ? '中文' : 'EN'}
                      </span>
                      {paper.year && (
                        <span className="font-semibold tabular-nums text-[var(--color-ink)]">{paper.year}</span>
                      )}
                      <span>{formatAuthors(paper.authors)}</span>

                      {paper.venue && (
                        <span className="inline-flex max-w-[240px] items-center gap-1 truncate rounded-md border border-[var(--border)] bg-[var(--surface)] px-2 py-0.5 text-[11px] font-semibold text-[var(--color-ink)]">
                          <BookOpen size={10.5} className="shrink-0 opacity-70" />
                          <span className="truncate">{paper.venue}</span>
                        </span>
                      )}

                      {formattedCites && (
                        <span className="inline-flex items-center gap-1 rounded-md bg-[var(--color-bg-mute)] px-2 py-0.5 text-[11px] font-semibold tabular-nums text-[var(--color-ink-soft)]">
                          <Quote size={10} className="shrink-0 opacity-70" />
                          <span>被引 {formattedCites}</span>
                        </span>
                      )}

                      {matched.map((src) => (
                        <span key={src} className="qiewen-source-badge">
                          {sourceLabel[src] ?? src}
                        </span>
                      ))}

                      {paper.pdfUrl && (
                        <span className="inline-flex items-center gap-1 rounded-md border border-[var(--fg)]/25 bg-[var(--color-bg-mute)] px-2 py-0.5 text-[11px] font-semibold text-[var(--color-ink)]">
                          <Unlock size={10} className="shrink-0" />
                          <span>{paper.oaSource === 'Unpaywall' ? 'OA PDF · Unpaywall' : 'OA PDF 直读'}</span>
                        </span>
                      )}

                      {paper.doi && (
                        <a
                          href={`https://doi.org/${paper.doi}`}
                          target="_blank"
                          rel="noreferrer"
                          className="truncate max-w-[240px] font-mono text-[11.5px] text-[var(--color-ink-mute)] hover:text-[var(--color-ink)] hover:underline"
                        >
                          DOI: {paper.doi}
                        </a>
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
                          title={
                            paper.pdfUrl
                              ? '自动下载开放获取 PDF 全文并解析入库'
                              : '通过 DOI 自动尝试 Unpaywall / OpenAlex 全文解锁入库'
                          }
                          className={`inline-flex min-h-[34px] items-center gap-1.5 rounded-full border px-4 text-xs font-semibold transition ${
                            importState === 'done'
                              ? 'border-[var(--border)] bg-[var(--color-bg-mute)] text-[var(--color-ink)]'
                              : paper.pdfUrl
                                ? 'border-[var(--fg)] bg-[var(--fg)] text-[var(--accent-on)] hover:opacity-90'
                                : 'border-[var(--color-border-strong)] bg-[var(--surface)] text-[var(--color-ink)] hover:border-[var(--fg)] hover:bg-[var(--color-bg-mute)]'
                          }`}
                        >
                          {importState === 'loading' ? (
                            <>
                              <Loader2 size={12.5} className="animate-spin" />
                              解析入库中…
                            </>
                          ) : importState === 'done' ? (
                            <>
                              <Check size={12.5} />
                              已入文献库
                            </>
                          ) : (
                            <>
                              <Download size={12.5} />
                              {importState === 'error'
                                ? '重试入库'
                                : paper.pdfUrl
                                  ? '一键导入文献库'
                                  : '尝试 OA 解锁入库'}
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

                    {importErr && (
                      <p className="mt-2 text-xs font-medium text-red-600">
                        {importErr}
                      </p>
                    )}
                  </div>

                  {/* Right-side Qiewen monochrome paper sheet preview */}
                  <div className="qiewen-paper-thumb" aria-hidden="true">
                    <div>
                      <div className="qiewen-thumb-header">
                        <div className="flex items-center justify-between text-[6.5px] font-mono uppercase tracking-wider text-[var(--color-ink-mute)]">
                          <span className="truncate">{primaryBadge}</span>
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
                      <span>{zhPaper ? 'ZH · 中文' : matched.length > 1 ? `${matched.length} SRC` : 'EN · SCI'}</span>
                      <span>{paper.pdfUrl ? 'OA PDF' : 'META'}</span>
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
