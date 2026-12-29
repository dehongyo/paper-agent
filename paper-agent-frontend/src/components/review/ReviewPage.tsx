import { useState, useEffect, useRef, useCallback } from 'react';
import { Upload, FileText, Play, Loader2, Send, Square } from 'lucide-react';
import ReactMarkdown from 'react-markdown';
import { listTemplates, uploadTemplate, streamReview, listReviewSessions, continueReview } from '../../api/review';
import { getPapers } from '../../api/client';
import type { ReviewTemplate, ReviewSessionResponse, PaperListItem, ReviewStartEvent } from '../../types';

type Tab = 'run' | 'history';

const REVIEW_SUBMITTING = '\u6b63\u5728\u63d0\u4ea4\u8bc4\u5ba1\u4efb\u52a1...';
const REVIEW_PREPARING = '\u6b63\u5728\u51c6\u5907\u8bc4\u5ba1...';
const REVIEW_DONE = '\u8bc4\u5ba1\u5b8c\u6210';
const REVIEW_CANCELED = '\u5df2\u53d6\u6d88\u8bc4\u5ba1';
const CURRENT_SECTION_LABEL = '\u5f53\u524d\u7ae0\u8282\uff1a';

export function ReviewPage() {
  const [tab, setTab] = useState<Tab>('run');

  // Paper selection
  const [papers, setPapers] = useState<PaperListItem[]>([]);
  const [selectedPaperId, setSelectedPaperId] = useState<number | null>(null);

  // Template selection
  const [templates, setTemplates] = useState<ReviewTemplate[]>([]);
  const [selectedTemplateId, setSelectedTemplateId] = useState<number | null>(null);

  // Review state
  const [reviewing, setReviewing] = useState(false);
  const [resultText, setResultText] = useState('');
  const [error, setError] = useState<string | null>(null);
  const [progressMessage, setProgressMessage] = useState('');
  const [progressSection, setProgressSection] = useState<string | null>(null);
  const [progressCurrent, setProgressCurrent] = useState<number | null>(null);
  const [progressTotal, setProgressTotal] = useState<number | null>(null);

  // Follow-up
  const [followUp, setFollowUp] = useState('');
  const [followUpLoading, setFollowUpLoading] = useState(false);
  const [followUpHistory, setFollowUpHistory] = useState<Array<{ role: 'user' | 'assistant'; content: string }>>([]);

  // History
  const [sessions, setSessions] = useState<ReviewSessionResponse[]>([]);

  const resultRef = useRef<HTMLDivElement>(null);
  const abortRef = useRef<AbortController | null>(null);
  const progressPercent = progressTotal ? Math.min(100, Math.round(((progressCurrent ?? 0) / progressTotal) * 100)) : (reviewing ? 5 : 0);

  const loadPapers = useCallback(async () => {
    try { setPapers(await getPapers()); } catch { /* ignore */ }
  }, []);

  const loadTemplates = useCallback(async () => {
    try { setTemplates(await listTemplates()); } catch { /* ignore */ }
  }, []);

  const loadSessions = useCallback(async () => {
    try { setSessions(await listReviewSessions()); } catch { /* ignore */ }
  }, []);

  useEffect(() => { loadPapers(); loadTemplates(); }, [loadPapers, loadTemplates]);

  const handleUploadTemplate = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    try {
      await uploadTemplate(file);
      await loadTemplates();
      e.target.value = '';
    } catch (err: any) {
      setError(err.message);
    }
  };

  const startReview = () => {
    if (!selectedPaperId || !selectedTemplateId) return;
    setError(null);
    setResultText('');
    setFollowUpHistory([]);
    setProgressMessage(REVIEW_SUBMITTING);
    setProgressSection(null);
    setProgressCurrent(null);
    setProgressTotal(null);
    setReviewing(true);

    abortRef.current = streamReview(
      { paperId: selectedPaperId, templateId: selectedTemplateId },
      (text) => { setResultText((prev) => prev + text); },
      (event: ReviewStartEvent) => {
        setProgressMessage(event.message || '');
        setProgressSection(event.sectionTitle);
        setProgressCurrent(event.current);
        setProgressTotal(event.total);
      },
      () => {
        setProgressMessage(REVIEW_DONE);
        setReviewing(false);
        loadSessions();
      },
      (err) => {
        setError(err.message);
        setReviewing(false);
      }
    );
  };

  const cancelReview = () => {
    abortRef.current?.abort();
    setProgressMessage(REVIEW_CANCELED);
    setReviewing(false);
  };

  const sendFollowUp = async () => {
    if (!followUp.trim()) return;
    const sessions = await listReviewSessions();
    const latestSession = sessions.find(s => s.status === 'completed');
    if (!latestSession) { setError('No completed review session found'); return; }
    setFollowUpLoading(true);
    setFollowUpHistory((prev) => [...prev, { role: 'user' as const, content: followUp }]);
    const q = followUp;
    setFollowUp('');
    try {
      const answer = await continueReview({ sessionId: latestSession.id, message: q });
      setFollowUpHistory((prev) => [...prev, { role: 'assistant' as const, content: answer }]);
    } catch (err: any) {
      setError(err.message);
    }
    setFollowUpLoading(false);
  };

  // Auto-scroll review result
  useEffect(() => {
    if (resultRef.current) resultRef.current.scrollTop = resultRef.current.scrollHeight;
  }, [resultText]);

  return (
    <div className="flex flex-col h-full">
      {/* Header */}
      <header className="flex flex-wrap items-center justify-between gap-4 px-8 py-4 border-b border-[var(--color-border)] bg-[var(--surface)]">
        <div>
          <p className="eyebrow">PEER REVIEW</p>
          <h1 className="text-xl font-extrabold tracking-tight text-[var(--color-ink)]">论文深度评审</h1>
          <p className="mt-0.5 text-xs text-[var(--color-ink-mute)]">按评审模板逐章审读论文，出具带原文引用的审稿意见并支持多轮追问</p>
        </div>
        <div className="inline-flex items-center gap-1 rounded-[11px] border border-[var(--border)] bg-[var(--color-bg-mute)] p-1">
          <button
            type="button"
            onClick={() => setTab('run')}
            className={`px-3.5 py-1.5 text-xs font-semibold rounded-[8px] transition ${
              tab === 'run' ? 'bg-[var(--surface)] text-[var(--color-ink)] shadow-xs' : 'text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]'
            }`}
          >
            执行评审
          </button>
          <button
            type="button"
            onClick={() => { setTab('history'); void loadSessions(); }}
            className={`px-3.5 py-1.5 text-xs font-semibold rounded-[8px] transition ${
              tab === 'history' ? 'bg-[var(--surface)] text-[var(--color-ink)] shadow-xs' : 'text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]'
            }`}
          >
            评审记录
          </button>
        </div>
      </header>

      {tab === 'run' ? (
        <div className="flex flex-1 min-h-0 overflow-hidden">
          {/* Left panel: config */}
          <aside className="w-[340px] shrink-0 border-r border-[var(--color-border)] bg-[var(--surface-warm)]/45 p-6 space-y-5 overflow-y-auto">
            {/* Paper selector */}
            <div>
              <label className="field-label">选择待审论文</label>
              <select
                className="control text-sm"
                value={selectedPaperId ?? ''}
                onChange={(e) => setSelectedPaperId(e.target.value ? Number(e.target.value) : null)}
                disabled={reviewing}
              >
                <option value="">-- 请选择已就绪论文 --</option>
                {papers.filter(p => p.status === 'READY').map((p) => (
                  <option key={p.id} value={p.id}>{p.title}</option>
                ))}
              </select>
            </div>

            {/* Template selector */}
            <div>
              <label className="field-label">选择评审模板</label>
              <select
                className="control text-sm"
                value={selectedTemplateId ?? ''}
                onChange={(e) => setSelectedTemplateId(e.target.value ? Number(e.target.value) : null)}
                disabled={reviewing}
              >
                <option value="">-- 请选择评审模板 --</option>
                {templates.map((t) => (
                  <option key={t.id} value={t.id}>
                    {t.type === 'builtin' ? '[内置] ' : '[自定义] '}{t.name}
                  </option>
                ))}
              </select>
            </div>

            {/* Upload template */}
            <div>
              <label className="field-label">上传自定义审稿模板</label>
              <label className="mt-1.5 flex items-center justify-center gap-2 w-full rounded-[12px] border border-dashed border-[var(--color-border-strong)] bg-[var(--surface)] px-3 py-3.5 text-xs font-medium text-[var(--color-ink-soft)] cursor-pointer hover:border-[var(--fg)] hover:text-[var(--color-ink)] transition">
                <Upload size={14} />
                上传 PDF / DOC / DOCX 模板
                <input type="file" accept=".pdf,.doc,.docx" className="hidden" onChange={handleUploadTemplate} />
              </label>
            </div>

            {/* Start button */}
            {reviewing ? (
              <button
                type="button"
                onClick={cancelReview}
                className="danger-button w-full"
              >
                <Square size={14} />
                <span className="button-label">取消当前评审</span>
              </button>
            ) : (
              <button
                type="button"
                onClick={startReview}
                disabled={!selectedPaperId || !selectedTemplateId}
                className="primary-button w-full"
              >
                <Play size={15} />
                <span className="button-label">开始深度评审</span>
              </button>
            )}

            {reviewing && (
              <div className="rounded-[12px] border border-[var(--color-border)] bg-[var(--surface)] p-3.5">
                <div className="flex items-center gap-2 text-xs font-semibold text-[var(--color-ink)]">
                  <Loader2 size={14} className="animate-spin text-[var(--color-primary)]" />
                  <span>{progressMessage || REVIEW_PREPARING}</span>
                </div>
                {progressSection && (
                  <div className="mt-2 text-xs text-[var(--color-ink-mute)]">{CURRENT_SECTION_LABEL}{progressSection}</div>
                )}
                {progressTotal && (
                  <div className="mt-3">
                    <div className="mb-1 flex justify-between text-[11px] text-[var(--color-ink-mute)]">
                      <span>{progressCurrent ?? 0}/{progressTotal}</span>
                      <span>{progressPercent}%</span>
                    </div>
                    <div className="h-1.5 overflow-hidden rounded-full bg-[var(--color-bg-mute)]">
                      <div className="h-full rounded-full bg-[var(--fg)] transition-all" style={{ width: `${progressPercent}%` }} />
                    </div>
                  </div>
                )}
              </div>
            )}

            {error && (
              <div className="rounded-[12px] bg-red-50 border border-red-200 p-3 text-xs font-medium text-red-600">{error}</div>
            )}
          </aside>

          {/* Right panel: result */}
          <div className="flex-1 flex flex-col min-w-0 bg-[var(--surface)]">
            <div ref={resultRef} className="flex-1 overflow-y-auto px-8 py-7">
              <div className="mx-auto max-w-[1040px] h-full">
                {resultText ? (
                  <div className="message-bubble message-bubble-assistant p-7">
                    <ReactMarkdown>{resultText}</ReactMarkdown>
                  </div>
                ) : reviewing ? (
                  <div className="flex flex-col items-center justify-center h-full gap-3 text-[var(--color-ink-mute)]">
                    <Loader2 size={24} className="animate-spin text-[var(--color-ink)]" />
                    <span className="text-sm">{progressMessage || REVIEW_PREPARING}</span>
                  </div>
                ) : (
                  <div className="flex flex-col items-center justify-center h-full text-center text-[var(--color-ink-mute)]">
                    <div className="mb-4 flex h-12 w-12 items-center justify-center rounded-[12px] border border-[var(--border)] bg-[var(--color-bg-mute)] text-[var(--color-ink)]">
                      <FileText size={22} />
                    </div>
                    <p className="text-base font-bold text-[var(--color-ink)]">准备开始论文审读</p>
                    <p className="mt-1.5 max-w-md text-sm text-[var(--color-ink-mute)]">
                      在左侧选择目标论文与审稿模板后点击「开始深度评审」，系统将逐章提取证据并流式生成审稿报告。
                    </p>
                  </div>
                )}
              </div>
            </div>

            {/* Follow-up chat */}
            {resultText && !reviewing && (
              <div className="border-t border-[var(--color-border)] bg-[var(--surface)] px-8 py-4">
                <div className="mx-auto max-w-[1040px]">
                  {followUpHistory.length > 0 && (
                    <div className="mb-3 max-h-56 overflow-y-auto space-y-2.5 pr-1">
                      {followUpHistory.map((msg, i) => (
                        <div key={i} className={msg.role === 'user' ? 'flex justify-end' : 'flex justify-start'}>
                          <div className={`max-w-[82%] rounded-[14px] border px-4 py-2.5 text-sm leading-relaxed ${
                            msg.role === 'user'
                              ? 'border-[var(--fg)] bg-[var(--fg)] text-[var(--accent-on)]'
                              : 'border-[var(--border)] bg-[var(--color-bg-mute)] text-[var(--color-ink)]'
                          }`}>
                            <div className="whitespace-pre-wrap">{msg.content}</div>
                          </div>
                        </div>
                      ))}
                    </div>
                  )}
                  <div className="flex gap-2.5">
                    <input
                      className="control flex-1 text-sm"
                      placeholder="针对上述评审意见继续追问（如：实验部分具体缺少哪些消融对比？）…"
                      value={followUp}
                      onChange={(e) => setFollowUp(e.target.value)}
                      onKeyDown={(e) => { if (e.key === 'Enter' && !e.shiftKey) { e.preventDefault(); void sendFollowUp(); } }}
                    />
                    <button
                      type="button"
                      onClick={() => void sendFollowUp()}
                      disabled={!followUp.trim() || followUpLoading}
                      className="primary-button px-5"
                    >
                      {followUpLoading ? <Loader2 size={16} className="animate-spin" /> : <Send size={15} />}
                      <span className="button-label">追问</span>
                    </button>
                  </div>
                </div>
              </div>
            )}
          </div>
        </div>
      ) : (
        /* History tab */
        <div className="flex-1 overflow-y-auto px-8 py-7">
          <div className="mx-auto max-w-[1180px]">
            {sessions.length === 0 ? (
              <div className="surface flex flex-col items-center justify-center py-20 text-[var(--color-ink-mute)]">
                <FileText size={40} strokeWidth={1.2} className="mb-3 opacity-45" />
                <p className="text-sm font-bold text-[var(--color-ink)]">暂无历史评审记录</p>
                <p className="mt-1 text-xs">完成一次论文评审后，审稿报告将自动保存在此处。</p>
              </div>
            ) : (
              <div className="qiewen-feed-list">
                {sessions.map((s) => (
                  <div key={s.id} className="rounded-[16px] border border-[var(--color-border)] bg-[var(--surface)] p-5 shadow-[var(--shadow-sm)]">
                    <div className="flex items-start justify-between gap-4 mb-1.5">
                      <span className="text-base font-bold text-[var(--color-ink)]">{s.paperTitle}</span>
                      <span className={`pill shrink-0 ${
                        s.status === 'completed'
                          ? 'bg-[var(--fg)] text-[var(--accent-on)]'
                          : s.status === 'error'
                            ? 'bg-red-50 text-red-700'
                            : 'bg-[var(--color-bg-mute)] text-[var(--color-ink-soft)]'
                      }`}>
                        {s.status === 'completed' ? '已完成' : s.status === 'error' ? '异常' : '进行中'}
                      </span>
                    </div>
                    <div className="text-xs text-[var(--color-ink-mute)]">
                      审稿模板：{s.templateName} · {new Date(s.createdAt).toLocaleString('zh-CN')}
                    </div>
                    {s.resultText && (
                      <details className="mt-3 group">
                        <summary className="inline-flex items-center gap-1 text-xs font-semibold text-[var(--color-ink)] cursor-pointer hover:underline">
                          展开完整评审报告
                        </summary>
                        <div className="mt-3 rounded-[12px] border border-[var(--border)] bg-[var(--color-bg-mute)]/50 p-5 text-sm leading-relaxed max-h-[520px] overflow-y-auto message-bubble">
                          <ReactMarkdown>{s.resultText}</ReactMarkdown>
                        </div>
                      </details>
                    )}
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>
      )}
    </div>
  );
}
