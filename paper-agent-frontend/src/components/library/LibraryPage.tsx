import { useCallback, useEffect, useState } from 'react';
import { PaperCard } from './PaperCard';
import { PaperEditPanel } from './PaperEditPanel';
import { PaperImport } from './PaperImport';
import { PaperUpload } from './PaperUpload';
import { PaperViewer } from './PaperViewer';
import { StatsDashboard } from './StatsDashboard';
import { deletePaper, getChatSessions, getPaper, getPaperStatus, getPapers, getTags, updatePaper } from '../../api/client';
import { useChatStore } from '../../store/chatStore';
import type { ChatSession, PaperListItem, PaperSummary, PaperUpdateRequest } from '../../types';
import type { View } from '../layout/Layout';
import {
  BarChart3,
  Filter,
  LayoutGrid,
  LayoutList,
  Loader2,
  Library,
  MessageCircle,
  Plus,
  RotateCcw,
  Search,
  X,
} from 'lucide-react';

interface Props {
  onNavigate: (view: View) => void;
}

export function LibraryPage({ onNavigate }: Props) {
  const [papers, setPapers] = useState<PaperListItem[]>([]);
  const [isLoading, setIsLoading] = useState(true);
  const [isSaving, setIsSaving] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [paperSaved, setPaperSaved] = useState(false);
  const [query, setQuery] = useState('');
  const [status, setStatus] = useState('');
  const [tag, setTag] = useState('');
  const [tags, setTags] = useState<string[]>([]);
  const [editingPaper, setEditingPaper] = useState<PaperSummary | null>(null);
  const [viewingPaper, setViewingPaper] = useState<PaperListItem | null>(null);
  const [chatPaper, setChatPaper] = useState<PaperListItem | null>(null);
  const [chatSessions, setChatSessions] = useState<ChatSession[]>([]);
  const [isLoadingSessions, setIsLoadingSessions] = useState(false);
  const [showStats, setShowStats] = useState(false);
  const [viewMode, setViewMode] = useState<'list' | 'grid'>('list');
  const openSession = useChatStore((state) => state.openSession);
  const createAndOpenSession = useChatStore((state) => state.createAndOpenSession);

  const loadPapers = useCallback(async (filters = { query, status, tag }) => {
    try {
      setIsLoading(true);
      setPapers(await getPapers({
        query: filters.query.trim() || undefined,
        status: filters.status || undefined,
        tag: filters.tag || undefined,
      }));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : '加载失败');
    } finally {
      setIsLoading(false);
    }
  }, [query, status, tag]);

  const loadTags = useCallback(async () => {
    try {
      setTags(await getTags());
    } catch (err) {
      console.error('加载标签失败:', err);
    }
  }, []);

  useEffect(() => {
    window.setTimeout(() => {
      void loadPapers({ query: '', status: '', tag: '' });
      void loadTags();
    }, 0);
  }, [loadPapers, loadTags]);

  // Poll papers that are still processing (not READY / ERROR)
  useEffect(() => {
    const processingPapers = papers.filter(
      (p) => p.status !== 'READY' && p.status !== 'ERROR'
    );
    if (processingPapers.length === 0) return;

    const interval = window.setInterval(async () => {
      let changed = false;
      const updated = [...papers];
      for (const paper of processingPapers) {
        try {
          const { status } = await getPaperStatus(paper.id);
          const idx = updated.findIndex((p) => p.id === paper.id);
          if (idx >= 0 && updated[idx].status !== status) {
            updated[idx] = { ...updated[idx], status };
            changed = true;
          }
        } catch {
          // ignore individual failures during polling
        }
      }
      if (changed) {
        setPapers(updated);
        // If all papers are now terminal, reload fully
        if (updated.every((p) => p.status === 'READY' || p.status === 'ERROR')) {
          await loadPapers();
          await loadTags();
        }
      }
    }, 3000);

    return () => window.clearInterval(interval);
  }, [papers]);

  const handleChat = async (paperId: number) => {
    const paper = papers.find((item) => item.id === paperId);
    if (!paper) return;
    setChatPaper(paper);
    setIsLoadingSessions(true);
    try {
      setChatSessions(await getChatSessions({ scope: 'paper', paperId }));
    } catch (err) {
      setError(err instanceof Error ? err.message : '加载历史对话失败');
    } finally {
      setIsLoadingSessions(false);
    }
  };

  const enterSession = async (session: ChatSession) => {
    await openSession(session);
    setChatPaper(null);
    onNavigate('chat');
  };

  const createSession = async () => {
    if (!chatPaper) return;
    await createAndOpenSession({
      title: `${chatPaper.title} 对话`,
      scope: 'paper',
      paperId: chatPaper.id,
    });
    setChatPaper(null);
    onNavigate('chat');
  };

  const handleEdit = async (paperId: number) => {
    try {
      setEditingPaper(await getPaper(paperId));
      setError(null);
    } catch (err) {
      setError(err instanceof Error ? err.message : '打开编辑面板失败');
    }
  };

  const handleSave = async (payload: PaperUpdateRequest) => {
    if (!editingPaper) return;
    setIsSaving(true);
    setPaperSaved(false);
    try {
      await updatePaper(editingPaper.id, payload);
      setEditingPaper(null);
      setPaperSaved(true);
      setTimeout(() => setPaperSaved(false), 2000);
      await loadPapers();
      await loadTags();
    } catch (err) {
      setError(err instanceof Error ? err.message : '保存失败');
    } finally {
      setIsSaving(false);
    }
  };

  const handleDelete = async (paperId: number) => {
    if (!window.confirm('确定删除这篇论文吗？')) return;
    try {
      await deletePaper(paperId);
      await loadPapers();
      await loadTags();
    } catch (err) {
      setError(err instanceof Error ? err.message : '删除失败');
    }
  };

  const applyFilters = () => void loadPapers();

  const resetFilters = () => {
    setQuery('');
    setStatus('');
    setTag('');
    void loadPapers({ query: '', status: '', tag: '' });
  };

  const handleUploaded = (paper: PaperSummary) => {
    setPapers((prev) => [{
      id: paper.id,
      title: paper.title,
      authors: paper.authors,
      filename: paper.filename,
      status: paper.status,
      summary: paper.summary,
      tags: paper.tags,
      doi: paper.doi,
      sourceUrl: paper.sourceUrl,
      publishedAt: paper.publishedAt,
      createdAt: paper.createdAt,
    }, ...prev]);
    void loadTags();
  };

  return (
    <div className="page-shell">
      <div className="page-content">
        <header className="page-header">
          <div>
            <p className="eyebrow">KNOWLEDGE BASE</p>
            <div className="flex items-center gap-3">
              <h1 className="page-title">文献知识库</h1>
              {!isLoading && (
                <span className="mt-1 rounded-full border border-[var(--border)] bg-[var(--color-bg-mute)] px-2.5 py-0.5 text-xs font-bold text-[var(--color-ink-soft)]">
                  {papers.length} 篇
                </span>
              )}
            </div>
            <p className="page-subtitle">统一管理本地 PDF 全文、标签、阅读标注与可溯源问答索引。</p>
          </div>
          <div className="flex flex-wrap items-center gap-2.5">
            {/* List / Grid view toggle */}
            <div className="inline-flex items-center rounded-[11px] border border-[var(--border)] bg-[var(--color-bg-mute)] p-0.5">
              <button
                type="button"
                onClick={() => setViewMode('list')}
                className={`inline-flex h-8 items-center gap-1.5 rounded-[9px] px-2.5 text-xs font-semibold transition ${
                  viewMode === 'list'
                    ? 'bg-[var(--surface)] text-[var(--color-ink)] shadow-xs'
                    : 'text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]'
                }`}
                title="切问式横向列表视图"
              >
                <LayoutList size={14} />
                <span>列表</span>
              </button>
              <button
                type="button"
                onClick={() => setViewMode('grid')}
                className={`inline-flex h-8 items-center gap-1.5 rounded-[9px] px-2.5 text-xs font-semibold transition ${
                  viewMode === 'grid'
                    ? 'bg-[var(--surface)] text-[var(--color-ink)] shadow-xs'
                    : 'text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]'
                }`}
                title="网格卡片视图"
              >
                <LayoutGrid size={14} />
                <span>网格</span>
              </button>
            </div>

            <button
              type="button"
              onClick={() => setShowStats((prev) => !prev)}
              className={`icon-button ${showStats ? 'border-[var(--fg)] bg-[var(--color-primary-soft)] text-[var(--color-ink)]' : ''}`}
              aria-label={showStats ? '隐藏统计' : '数据统计'}
              title={showStats ? '隐藏统计' : '数据统计'}
            >
              <BarChart3 size={17} />
            </button>
            <PaperImport onImported={handleUploaded} />
            <PaperUpload onUploaded={handleUploaded} />
          </div>
        </header>

        {showStats && <StatsDashboard />}

        <div className="surface library-filter-bar mb-6 grid gap-3 p-3 lg:grid-cols-[1fr_160px_180px_auto]">
          <label className="relative">
            <Search size={16} className="search-icon" />
            <input
              value={query}
              onChange={(event) => setQuery(event.target.value)}
              onKeyDown={(event) => {
                if (event.key === 'Enter') applyFilters();
              }}
              placeholder="搜索论文标题、作者、DOI 或摘要关键词…"
              className="control search-control text-sm"
            />
          </label>
          <select
            value={status}
            onChange={(event) => {
              const nextStatus = event.target.value;
              setStatus(nextStatus);
              void loadPapers({ query, status: nextStatus, tag });
            }}
            className="control px-3 text-sm"
          >
            <option value="">全部状态</option>
            <option value="READY">就绪</option>
            <option value="UPLOADED">已上传</option>
            <option value="PARSING">解析中</option>
            <option value="EMBEDDING">向量化中</option>
            <option value="ERROR">错误</option>
          </select>
          <select
            value={tag}
            onChange={(event) => {
              const nextTag = event.target.value;
              setTag(nextTag);
              void loadPapers({ query, status, tag: nextTag });
            }}
            className="control px-3 text-sm"
          >
            <option value="">全部标签</option>
            {tags.map((item) => (
              <option key={item} value={item}>{item}</option>
            ))}
          </select>
          <div className="flex gap-2">
            <button type="button" onClick={applyFilters} className="primary-button">
              <Filter size={15} />
              <span className="button-label">筛选</span>
            </button>
            <button type="button" onClick={resetFilters} className="icon-button h-[44px] w-[44px]" aria-label="重置筛选" title="重置筛选">
              <RotateCcw size={16} />
            </button>
          </div>
        </div>

        {isLoading && (
          viewMode === 'list' ? (
            <div className="qiewen-feed-list">
              {Array.from({ length: 4 }).map((_, i) => (
                <div key={i} className="qiewen-paper-card">
                  <div className="qiewen-paper-main space-y-3">
                    <div className="skeleton h-5 w-3/4" />
                    <div className="skeleton h-3.5 w-2/5" />
                    <div className="skeleton h-3.5 w-full" />
                    <div className="skeleton h-3.5 w-5/6" />
                    <div className="skeleton h-8 w-64 mt-2" />
                  </div>
                  <div className="qiewen-paper-thumb skeleton" />
                </div>
              ))}
            </div>
          ) : (
            <div className="grid gap-4 sm:grid-cols-2 lg:grid-cols-3 2xl:grid-cols-4">
              {Array.from({ length: 6 }).map((_, i) => (
                <div key={i} className="skeleton-card">
                  <div className="flex items-start justify-between gap-3 mb-4">
                    <div className="skeleton skeleton-avatar" />
                    <div className="skeleton" style={{ width: 52, height: 22, borderRadius: 999 }} />
                  </div>
                  <div className="skeleton skeleton-line skeleton-line-lg" style={{ height: 17 }} />
                  <div className="skeleton skeleton-line skeleton-line-md" />
                  <div className="skeleton skeleton-line skeleton-line-sm" style={{ marginBottom: 16 }} />
                  <div className="skeleton skeleton-line skeleton-line-xl" />
                  <div className="skeleton skeleton-line skeleton-line-lg" />
                  <div className="paper-card-actions" style={{ marginTop: 'auto' }}>
                    <div className="skeleton skeleton-btn" />
                    <div className="skeleton skeleton-btn" />
                    <div className="skeleton skeleton-btn" />
                  </div>
                </div>
              ))}
            </div>
          )
        )}

        {error && (
          <div className="surface-solid py-12 text-center">
            <p className="text-sm font-semibold text-red-600">{error}</p>
            <button onClick={() => void loadPapers()} className="mt-3 text-sm font-bold text-[var(--color-ink)]">
              重试
            </button>
          </div>
        )}
        {paperSaved && (
          <div className="surface-solid mb-5 p-4 text-sm font-semibold text-green-700">
            论文信息已保存。
          </div>
        )}

        {!isLoading && !error && papers.length === 0 && (
          <div className="surface library-empty-state flex flex-col items-center gap-3 text-[var(--color-ink-mute)]">
            <Library size={48} strokeWidth={1.2} />
            <p className="font-bold text-[var(--color-ink)]">还没有符合条件的论文</p>
            <p className="text-sm">上传论文或调整筛选条件后再试。</p>
          </div>
        )}

        {!isLoading && papers.length > 0 && (
          <div className={viewMode === 'list' ? 'qiewen-feed-list' : 'grid library-grid sm:grid-cols-2 lg:grid-cols-3 2xl:grid-cols-4'}>
            {papers.map((paper) => (
              <PaperCard
                key={paper.id}
                paper={paper}
                viewMode={viewMode}
                onChat={handleChat}
                onEdit={handleEdit}
                onDelete={handleDelete}
                onView={setViewingPaper}
              />
            ))}
          </div>
        )}

        {editingPaper && (
          <PaperEditPanel
            paper={editingPaper}
            isSaving={isSaving}
            onClose={() => setEditingPaper(null)}
            onSave={handleSave}
          />
        )}

        {viewingPaper && (
          <PaperViewer paper={viewingPaper} onClose={() => setViewingPaper(null)} />
        )}

        {chatPaper && (
          <div className="fixed inset-0 z-50 flex items-center justify-center session-picker-backdrop bg-black/20 px-4 backdrop-blur-sm">
            <div className="surface-solid session-picker-dialog overflow-hidden rounded-[var(--radius-lg)] w-full max-w-xl p-5 shadow-[var(--shadow-lg)]">
              <div className="flex items-start justify-between gap-4">
                <div>
                  <p className="eyebrow">PAPER CHAT HISTORY</p>
                  <h2 className="mt-1 line-clamp-2 text-xl font-extrabold text-[var(--color-ink)]">{chatPaper.title}</h2>
                  <p className="mt-2 text-sm text-[var(--color-ink-mute)]">选择一个历史会话继续，或新建会话。</p>
                </div>
                <button
                  type="button"
                  onClick={() => setChatPaper(null)}
                  className="icon-button"
                  aria-label="关闭历史对话"
                >
                  <X size={16} />
                </button>
              </div>

              <div className="mt-5 space-y-2">
                {isLoadingSessions && (
                  <div className="flex items-center justify-center gap-2 py-8 text-sm text-[var(--color-ink-mute)]">
                    <Loader2 size={18} className="animate-spin" />
                    加载历史对话...
                  </div>
                )}

                {!isLoadingSessions && chatSessions.length === 0 && (
                  <div className="rounded-[var(--radius-sm)] border border-[var(--color-border)] bg-[var(--color-primary-soft)] px-4 py-8 text-center text-sm text-[var(--color-ink-mute)]">
                    这篇论文还没有历史对话。
                  </div>
                )}

                {!isLoadingSessions && chatSessions.map((session) => (
                  <button
                    key={session.id}
                    type="button"
                    onClick={() => void enterSession(session)}
                    className="flex w-full items-center justify-between gap-3 rounded-[var(--radius-sm)] border border-[var(--color-border)] bg-[var(--surface)] px-4 py-3 text-left transition hover:border-[var(--color-border-strong)] hover:bg-[var(--color-primary-soft)]"
                  >
                    <span>
                      <span className="block text-sm font-bold text-[var(--color-ink)]">{session.title}</span>
                      <span className="mt-1 block text-xs text-[var(--color-ink-mute)]">
                        最近更新 {new Date(session.updatedAt).toLocaleString('zh-CN')}
                      </span>
                    </span>
                    <MessageCircle size={17} className="text-[var(--color-ink)]" />
                  </button>
                ))}
              </div>

              <button type="button" onClick={() => void createSession()} className="primary-button mt-5 w-full">
                <Plus size={16} />
                新建会话
              </button>
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
