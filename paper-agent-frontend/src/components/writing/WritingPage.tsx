import { useState, useRef, useEffect } from 'react';
import { exportWriting, generateDraft, generateOutline, saveWritingVersion } from '../../api/client';
import type { CitationStyle, ReferenceItem, WritingLength, WritingRequest, WritingResponse, WritingType } from '../../types';
import { Clock, Save, Loader2, Check, ChevronRight, Zap } from 'lucide-react';
import { streamAutonomousWriting, confirmPhase } from '../../api/autonomous-writing';
import type { AutonomousWritingPhaseEvent } from '../../types';
import { ExportPanel } from './ExportPanel';
import { PaperPicker } from './PaperPicker';
import { ReferenceList } from './ReferenceList';
import { VersionManager } from './VersionManager';
import { WritingConfigPanel } from './WritingConfigPanel';
import { WritingEditor } from './WritingEditor';
import { WritingEvidencePanel } from './WritingEvidencePanel';

const emptyResponse: WritingResponse = {
  topic: '',
  outline: '',
  draft: '',
  references: [],
  evidence: [],
  exportMarkdown: '',
  exportLatex: '',
};

export function WritingPage() {
  const [topic, setTopic] = useState('');
  const [scope, setScope] = useState<'library' | 'selected'>('library');
  const [selectedPaperIds, setSelectedPaperIds] = useState<number[]>([]);
  const [writingType, setWritingType] = useState<WritingType>('literature-review');
  const [language, setLanguage] = useState<'zh' | 'en'>('zh');
  const [length, setLength] = useState<WritingLength>('standard');
  const [citationStyle, setCitationStyle] = useState<CitationStyle>('gbt7714');
  const [result, setResult] = useState<WritingResponse>(emptyResponse);
  const [isLoading, setIsLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [showVersions, setShowVersions] = useState(false);
  const [versionSaved, setVersionSaved] = useState(false);

  // Autonomous writing state
  const [autoMode, setAutoMode] = useState(false);
  const [autoSessionId, setAutoSessionId] = useState<number | null>(null);
  const [autoPhase, setAutoPhase] = useState<string>('');
  const [autoPhaseStatus, setAutoPhaseStatus] = useState<string>('');
  const [autoData, setAutoData] = useState<any>(null);
  const [autoTopic, setAutoTopic] = useState('');
  const [autoLoading, setAutoLoading] = useState(false);
  const abortRef = useRef<AbortController | null>(null);

  const buildRequest = (): WritingRequest => ({
    topic,
    scope,
    paperIds: scope === 'selected' ? selectedPaperIds : [],
    writingType,
    language,
    length,
    citationStyle,
    outline: result.outline,
    draft: result.draft,
  });

  const PHASES = [
    { key: 'topic_analysis', label: '主题分析' },
    { key: 'literature_search', label: '文献检索' },
    { key: 'import_papers', label: '导入论文' },
    { key: 'outline', label: '大纲' },
    { key: 'draft', label: '草稿' },
    { key: 'review', label: '审校' },
    { key: 'done', label: '完成' },
  ];

  const getPhaseIndex = (phase: string) => {
    const clean = phase.replace('_completed', '');
    return PHASES.findIndex(p => p.key === clean);
  };

  const startAutonomous = () => {
    if (!autoTopic.trim()) return;
    setAutoLoading(true);
    setAutoPhase('');
    setAutoData(null);
    abortRef.current = streamAutonomousWriting(
      autoTopic,
      (event: AutonomousWritingPhaseEvent) => {
        setAutoPhase(event.phase);
        setAutoPhaseStatus(event.status);
        if (event.data) {
          setAutoData(event.data);
          if (event.data.sessionId) setAutoSessionId(event.data.sessionId);
        }
        if (event.phase === 'topic_analysis' && event.status === 'completed') {
          setAutoLoading(false);
        }
      },
      (err: Error) => {
        console.error('Autonomous writing error:', err);
        setAutoLoading(false);
      }
    );
  };

  const handleConfirmPhase = async (extra?: Record<string, any>) => {
    const phase = autoPhase.replace('_completed', '');
    setAutoLoading(true);
    await confirmPhase(autoSessionId || 0, phase, extra);
    // The SSE stream will update autoPhase/autoData
    setAutoLoading(false);
  };

  // Cleanup abort on unmount
  useEffect(() => {
    return () => {
      abortRef.current?.abort();
    };
  }, []);

  const run = async (action: 'outline' | 'draft' | 'export') => {
    setIsLoading(true);
    setError(null);
    try {
      const request = buildRequest();
      const response =
        action === 'outline'
          ? await generateOutline(request)
          : action === 'draft'
            ? await generateDraft(request)
            : await exportWriting(request);
      setResult(response);
    } catch (err) {
      setError(err instanceof Error ? err.message : '生成失败，请稍后重试。');
    } finally {
      setIsLoading(false);
    }
  };

  const handleSaveVersion = async () => {
    if (!topic.trim() || !result.draft.trim()) return;
    setError(null);
    try {
      await saveWritingVersion({
        topic,
        outline: result.outline,
        draft: result.draft,
        references: result.references,
      });
      setVersionSaved(true);
      setTimeout(() => setVersionSaved(false), 2000);
    } catch (err) {
      setError(err instanceof Error ? err.message : '保存版本失败');
    }
  };

  const handleLoadVersion = (data: { outline: string; draft: string; references: ReferenceItem[] }) => {
    setResult((prev) => ({
      ...prev,
      outline: data.outline,
      draft: data.draft,
      references: data.references,
    }));
  };

  return (
    <div className="page-shell">
      <div className="page-content writing-page-content">
        <header className="page-header">
          <div>
            <p className="eyebrow">WRITING STUDIO</p>
            <h1 className="page-title">综述写作工作台</h1>
            <p className="page-subtitle">基于本地文献证据生成综述大纲、草稿、参考文献，支持 Markdown / LaTeX 导出与 6 阶段自主综述。</p>
          </div>
          <div className="writing-page-actions">
            {/* Mode toggle */}
            <div className="inline-flex items-center gap-1 rounded-[11px] border border-[var(--border)] bg-[var(--color-bg-mute)] p-1">
              <button
                type="button"
                onClick={() => setAutoMode(false)}
                className={`rounded-[8px] px-3 py-1.5 text-xs font-semibold transition ${
                  !autoMode ? 'bg-[var(--surface)] text-[var(--color-ink)] shadow-xs' : 'text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]'
                }`}
              >
                手动编排
              </button>
              <button
                type="button"
                onClick={() => setAutoMode(true)}
                className={`inline-flex items-center gap-1 rounded-[8px] px-3 py-1.5 text-xs font-semibold transition ${
                  autoMode ? 'bg-[var(--surface)] text-[var(--color-ink)] shadow-xs' : 'text-[var(--color-ink-mute)] hover:text-[var(--color-ink)]'
                }`}
              >
                <Zap size={13} />
                自主综述 Agent
              </button>
            </div>

            {!autoMode && (
              <>
                <button
                  type="button"
                  onClick={() => void handleSaveVersion()}
                  disabled={isLoading || !topic.trim() || !result.draft.trim()}
                  className="secondary-button"
                >
                  <Save size={16} />
                  <span className="button-label">保存版本</span>
                </button>
                <button
                  type="button"
                  onClick={() => setShowVersions(true)}
                  className="secondary-button"
                >
                  <Clock size={16} />
                  <span className="button-label">版本历史</span>
                </button>
              </>
            )}
          </div>
        </header>

        {!autoMode ? (<>
          {error && (
          <div className="surface-solid mb-5 p-4 text-sm font-semibold text-red-600">
            {error}
          </div>
        )}
        {versionSaved && (
          <div className="surface-solid mb-5 p-4 text-sm font-semibold text-green-700">
            版本已保存。
          </div>
        )}

        <div className="writing-workspace-grid">
          <aside className="writing-config">
            <WritingConfigPanel
              topic={topic}
              writingType={writingType}
              language={language}
              length={length}
              citationStyle={citationStyle}
              isLoading={isLoading}
              onTopicChange={setTopic}
              onWritingTypeChange={setWritingType}
              onLanguageChange={setLanguage}
              onLengthChange={setLength}
              onCitationStyleChange={setCitationStyle}
              onGenerateOutline={() => void run('outline')}
              onGenerateDraft={() => void run('draft')}
            />
            <PaperPicker
              scope={scope}
              selectedPaperIds={selectedPaperIds}
              onScopeChange={setScope}
              onSelectionChange={setSelectedPaperIds}
            />
          </aside>

          <main className="writing-editor">
            {isLoading && !result.outline && !result.draft ? (
              <div className="surface p-5">
                <div className="skeleton skeleton-line-lg" style={{ height: 16, marginBottom: 20 }} />
                <div className="skeleton" style={{ height: 160, borderRadius: 'var(--radius-sm)', marginBottom: 20 }} />
                <div className="skeleton skeleton-line-md" style={{ height: 14, marginBottom: 16 }} />
                <div className="skeleton" style={{ height: 360, borderRadius: 'var(--radius-sm)' }} />
              </div>
            ) : (
              <WritingEditor
                outline={result.outline}
                draft={result.draft}
                onOutlineChange={(outline) => setResult((prev) => ({ ...prev, outline }))}
                onDraftChange={(draft) => setResult((prev) => ({ ...prev, draft }))}
              />
            )}
            <div className="writing-export-action">
              <button type="button" onClick={() => void run('export')} disabled={isLoading || !result.draft.trim()} className="secondary-button">
                重新生成导出
              </button>
            </div>
            <ReferenceList references={result.references} />
            <ExportPanel markdown={result.exportMarkdown} latex={result.exportLatex} />
          </main>

          <aside className="writing-evidence">
            <WritingEvidencePanel evidence={result.evidence} />
          </aside>
        </div>

        {showVersions && (
          <VersionManager
            topic={topic}
            outline={result.outline}
            draft={result.draft}
            references={result.references}
            onLoad={handleLoadVersion}
            onClose={() => setShowVersions(false)}
          />
        )}
        </>) : (
          <div className="surface flex flex-col overflow-hidden">
            {/* Phase progress bar */}
            <div className="flex items-center gap-1.5 border-b border-[var(--color-border)] bg-[var(--color-bg-mute)]/50 px-6 py-3.5 overflow-x-auto">
              {PHASES.map((p, i) => {
                const currentIdx = getPhaseIndex(autoPhase);
                const isCompleted = i < currentIdx || (i === currentIdx && autoPhaseStatus === 'completed');
                const isCurrent = i === currentIdx && autoPhaseStatus === 'in_progress';
                return (
                  <div key={p.key} className="flex items-center gap-1.5 shrink-0">
                    {i > 0 && <ChevronRight size={13} className="text-[var(--color-ink-mute)]" />}
                    <div className={`flex items-center gap-1.5 rounded-full px-3 py-1 text-xs font-semibold ${
                      isCompleted
                        ? 'bg-[var(--fg)] text-[var(--accent-on)]'
                        : isCurrent
                          ? 'border border-[var(--fg)] bg-[var(--surface)] text-[var(--color-ink)]'
                          : 'text-[var(--color-ink-mute)]'
                    }`}>
                      {isCompleted ? <Check size={12} /> : isCurrent ? <Loader2 size={12} className="animate-spin" /> : null}
                      {p.label}
                    </div>
                  </div>
                );
              })}
            </div>

            {/* Phase content area */}
            <div className="flex-1 overflow-y-auto p-8">
              {autoPhase === '' && !autoLoading && (
                /* Topic input */
                <div className="max-w-2xl mx-auto py-12">
                  <p className="eyebrow">AUTONOMOUS SURVEY AGENT</p>
                  <h3 className="mt-1 text-xl font-extrabold text-[var(--color-ink)]">6 阶段自主文献综述</h3>
                  <p className="text-sm text-[var(--color-ink-mute)] mt-1.5 mb-5">
                    输入研究主题，Agent 将依次完成：选题拆解 → 多源文献检索 → 自动下载入库 → 大纲生成 → 全文撰写 → 自审修订（关键节点由你确认）。
                  </p>
                  <div className="flex flex-col gap-3 sm:flex-row">
                    <input
                      className="control flex-1 text-sm"
                      placeholder="输入综述研究主题（例如：大语言模型测试时扩展与推理增强研究综述）…"
                      value={autoTopic}
                      onChange={e => setAutoTopic(e.target.value)}
                      onKeyDown={e => e.key === 'Enter' && startAutonomous()}
                    />
                    <button
                      onClick={startAutonomous}
                      disabled={!autoTopic.trim()}
                      className="primary-button px-6"
                    >
                      <Zap size={15} />
                      <span className="button-label">启动自主综述</span>
                    </button>
                  </div>
                </div>
              )}

              {autoPhase === 'topic_analysis' && autoPhaseStatus === 'completed' && autoData && (
                /* Topic analysis result */
                <div className="max-w-4xl mx-auto">
                  <h3 className="text-base font-bold mb-3 text-[var(--color-ink)]">阶段 1：选题分析结果</h3>
                  <div className="rounded-[14px] border border-[var(--border)] p-5 space-y-4 bg-[var(--surface)]">
                    <div>
                      <span className="text-xs font-semibold text-[var(--color-ink-mute)]">核心主题</span>
                      <p className="text-sm font-semibold text-[var(--color-ink)] mt-1">{autoData?.topic || autoTopic}</p>
                    </div>
                    <div>
                      <span className="text-xs font-semibold text-[var(--color-ink-mute)]">拆解子方向</span>
                      <div className="flex flex-wrap gap-1.5 mt-1.5">
                        {(autoData?.subtopics || []).map((s: string, i: number) => (
                          <span key={i} className="qiewen-source-badge">{s}</span>
                        ))}
                      </div>
                    </div>
                    <div>
                      <span className="text-xs font-semibold text-[var(--color-ink-mute)]">检索关键词组</span>
                      <div className="flex flex-wrap gap-1.5 mt-1.5">
                        {(autoData?.keywords || []).map((k: string, i: number) => (
                          <span key={i} className="rounded-full border border-[var(--border)] bg-[var(--surface)] px-2.5 py-0.5 font-mono text-xs text-[var(--color-ink)]">{k}</span>
                        ))}
                      </div>
                    </div>
                  </div>
                  <button onClick={() => void handleConfirmPhase()} className="primary-button mt-5 w-full">
                    确认选题方案，开始检索文献
                  </button>
                </div>
              )}

              {autoPhase === 'literature_search' && (
                <div className="flex flex-col items-center justify-center py-20">
                  <Loader2 size={24} className="animate-spin mb-3 text-[var(--color-ink)]" />
                  <p className="text-sm text-[var(--color-ink-mute)]">AI 正在调用检索工具自主筛选多源学术文献...</p>
                </div>
              )}

              {autoPhase === 'literature_search_completed' && (
                <div className="max-w-4xl mx-auto">
                  <h3 className="text-base font-bold mb-3 text-[var(--color-ink)]">阶段 2：文献检索完成</h3>
                  <div className="rounded-[14px] border border-[var(--border)] p-5 bg-[var(--surface)]">
                    <pre className="text-xs leading-relaxed text-[var(--color-ink-soft)] whitespace-pre-wrap max-h-96 overflow-y-auto">{autoData?.result || ''}</pre>
                  </div>
                  <button onClick={() => void handleConfirmPhase()} className="primary-button mt-5 w-full">
                    确认检索列表，批量导入并向量化论文
                  </button>
                </div>
              )}

              {/* Import progress */}
              {(autoPhase === 'import_papers' || autoPhase === 'import_papers_completed') && (
                <div className="max-w-xl mx-auto text-center py-10">
                  <h3 className="text-base font-bold mb-3 text-[var(--color-ink)]">阶段 3：导入与解析论文</h3>
                  {autoPhaseStatus === 'in_progress' && autoData && (
                    <div>
                      <Loader2 size={24} className="animate-spin mx-auto mb-3 text-[var(--color-ink)]" />
                      <p className="text-sm text-[var(--color-ink)]">正在处理：{autoData.currentTitle || ''}</p>
                      <div className="mt-3 w-full bg-[var(--color-bg-mute)] rounded-full h-2">
                        <div
                          className="bg-[var(--fg)] h-2 rounded-full transition-all"
                          style={{ width: `${autoData.total ? (autoData.completed / autoData.total) * 100 : 0}%` }}
                        />
                      </div>
                      <p className="text-xs text-[var(--color-ink-mute)] mt-1.5">{autoData.completed || 0} / {autoData.total || 0}</p>
                    </div>
                  )}
                  {autoPhaseStatus === 'completed' && autoData && (
                    <div>
                      <div className="mx-auto mb-3 flex h-10 w-10 items-center justify-center rounded-full bg-[var(--fg)] text-[var(--accent-on)]">
                        <Check size={20} />
                      </div>
                      <p className="text-sm font-semibold text-[var(--color-ink)]">已成功导入并向量化 {autoData.importedCount} 篇论文</p>
                      <button onClick={() => void handleConfirmPhase()} className="primary-button mt-5 px-8">
                        确认，生成综述大纲
                      </button>
                    </div>
                  )}
                </div>
              )}

              {/* Outline, Draft, Review phases — show data with confirm button */}
              {(autoPhase === 'outline_completed' || autoPhase === 'draft_completed' || autoPhase === 'done') && autoData && (
                <div className="max-w-5xl mx-auto">
                  <h3 className="text-base font-bold mb-3 text-[var(--color-ink)]">
                    {autoPhase === 'outline_completed' ? '阶段 4：综述大纲' :
                     autoPhase === 'draft_completed' ? '阶段 5：综述初稿' : '阶段 6：AI 自审终稿'}
                  </h3>
                  <div className="rounded-[14px] border border-[var(--border)] p-6 bg-[var(--surface)]">
                    <pre className="text-sm leading-7 text-[var(--color-ink)] whitespace-pre-wrap max-h-[540px] overflow-y-auto font-sans">
                      {autoData.outline || autoData.draft || autoData.finalDraft || ''}
                    </pre>
                  </div>
                  {autoPhase === 'outline_completed' && (
                    <button onClick={() => void handleConfirmPhase()} className="primary-button mt-5 w-full">
                      确认大纲，生成综述草稿
                    </button>
                  )}
                  {autoPhase === 'draft_completed' && (
                    <button onClick={() => void handleConfirmPhase()} className="primary-button mt-5 w-full">
                      确认初稿，执行 AI 自审修订
                    </button>
                  )}
                </div>
              )}

              {autoLoading && autoPhase === '' && (
                <div className="flex flex-col items-center justify-center py-20">
                  <Loader2 size={24} className="animate-spin mb-3 text-[var(--color-ink)]" />
                  <p className="text-sm text-[var(--color-ink-mute)]">正在分析综述主题...</p>
                </div>
              )}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
