import { useEffect, useRef, useState } from 'react';
import { ChatMessage } from './ChatMessage';
import { ChatInput } from './ChatInput';
import { SearchPanel } from './SearchPanel';
import { useChatStore } from '../../store/chatStore';
import { getChatSessions } from '../../api/client';
import type { ChatSession } from '../../types';
import {
  ArrowUpRight,
  BookOpen,
  Brain,
  CheckCircle2,
  FileText,
  History,
  Library,
  Loader2,
  PanelRightClose,
  PanelRightOpen,
  Plus,
  Search,
  X,
} from 'lucide-react';
import { MemoryPanel } from './MemoryPanel';
import { ModelSelectorPill } from '../settings/ModelSelectorPill';

const quickPills = [
  {
    icon: BookOpen,
    label: '核心贡献总结',
    prompt: '请总结这篇论文（或当前文献库核心论文）的研究背景、核心创新贡献与主要实验结论，并标注原文证据编号。',
  },
  {
    icon: Search,
    label: '研究方法剖析',
    prompt: '请分步拆解论文采用的核心研究方法、算法架构与关键设计动机，并引用原文片段说明。',
  },
  {
    icon: Library,
    label: '跨文献对比',
    prompt: '请横向对比文献库中相关工作的研究路线、实验基准与优缺点，梳理技术演进脉络。',
  },
  {
    icon: CheckCircle2,
    label: '关键证据核查',
    prompt: '支撑核心结论的关键实验数据与原文段落有哪些？是否存在未充分验证的假设或局限性？',
  },
];

const researchCases: Array<{
  docTitle: string;
  sectionLabel: string;
  highlightBadge: string;
  subChips: [string, string];
  rightNodes: [string, string, string];
  title: string;
  category: string;
  scope: 'library' | 'paper';
  prompt: string;
}> = [
  {
    docTitle: '领域文献脉络.md',
    sectionLabel: '综合梳理',
    highlightBadge: '多篇论文方法聚类',
    subChips: ['基线对比', '演进路径'],
    rightNodes: ['归纳核心共性假设', '提取关键指标差异', '输出可溯源引用链'],
    title: '从本地文献库多篇论文梳理技术演进脉络与研究空白',
    category: '文献综述',
    scope: 'library',
    prompt: '请基于当前全部文献库中的论文，按技术路线进行分类梳理，总结各代表方法解决的核心痛点、性能差异以及尚未解决的研究空白，并附带证据引用。',
  },
  {
    docTitle: '核心算法精读.md',
    sectionLabel: '结构拆解',
    highlightBadge: '模块机制与消融验证',
    subChips: ['公式推导', '实验配置'],
    rightNodes: ['核心架构输入输出', '关键超参与数据集', '消融实验增益来源'],
    title: '深挖论文核心算法设计动机，定位真正带来增益的关键模块',
    category: '深度精读',
    scope: 'paper',
    prompt: '请深入剖析当前论文的核心技术方案：它的每个关键模块分别解决什么问题？消融实验中哪一部分带来的性能提升最显著？请结合原文数据说明。',
  },
  {
    docTitle: '模拟审稿核查.md',
    sectionLabel: '审稿要点',
    highlightBadge: '证据充分性与边界',
    subChips: ['基线公平性', '极端场景'],
    rightNodes: ['核验结论证据支撑', '指出潜在失效边界', '给出补充实验建议'],
    title: '以顶会审稿人视角审视论证链条，排查实验漏洞与改进方向',
    category: '同行评审',
    scope: 'paper',
    prompt: '请站在严谨的学术审稿人视角审视当前论文：它的实验设计是否足以支撑全部核心声明？存在哪些对比基线缺失、泛化边界或方法局限？',
  },
];

export function ChatWindow() {
  const {
    messages,
    isLoading,
    sendMessage,
    selectedPaperId,
    setSelectedPaper,
    scope,
    setScope,
    openSession,
    clearMessages,
    activeSessionId,
    activeSessionTitle,
  } = useChatStore();
  const bottomRef = useRef<HTMLDivElement>(null);
  const [showSearchPanel, setShowSearchPanel] = useState(false);
  const [showHistoryPanel, setShowHistoryPanel] = useState(false);
  const [showMemoryPanel, setShowMemoryPanel] = useState(false);
  const [historySessions, setHistorySessions] = useState<ChatSession[]>([]);
  const [isLoadingHistory, setIsLoadingHistory] = useState(false);
  const [historyError, setHistoryError] = useState<string | null>(null);

  useEffect(() => {
    const el = bottomRef.current;
    if (el) {
      const container = el.closest('.overflow-y-auto');
      if (container) container.scrollTop = container.scrollHeight;
    }
  }, [messages]);

  useEffect(() => {
    if (!showHistoryPanel) return;

    let cancelled = false;
    setIsLoadingHistory(true);
    setHistoryError(null);
    getChatSessions({
      scope,
      paperId: scope === 'paper' ? selectedPaperId : null,
    })
      .then((sessions) => {
        if (!cancelled) setHistorySessions(sessions);
      })
      .catch((err) => {
        if (!cancelled) setHistoryError(err instanceof Error ? err.message : '加载历史会话失败');
      })
      .finally(() => {
        if (!cancelled) setIsLoadingHistory(false);
      });

    return () => {
      cancelled = true;
    };
  }, [showHistoryPanel, scope, selectedPaperId, activeSessionId]);

  const toggleHistoryPanel = () => {
    setShowHistoryPanel((prev) => !prev);
    setShowSearchPanel(false);
    setShowMemoryPanel(false);
  };

  const toggleSearchPanel = () => {
    setShowSearchPanel((prev) => !prev);
    setShowHistoryPanel(false);
    setShowMemoryPanel(false);
  };

  const toggleMemoryPanel = () => {
    setShowMemoryPanel((prev) => !prev);
    setShowHistoryPanel(false);
    setShowSearchPanel(false);
  };

  const openHistorySession = async (session: ChatSession) => {
    await openSession(session);
    setShowHistoryPanel(false);
  };

  const historyTitle = scope === 'library'
    ? '文献库问答历史'
    : selectedPaperId
      ? `论文 #${selectedPaperId} 问答历史`
      : '单篇论文问答历史';

  const scopeControls = (
    <>
      <div className="scope-switcher">
        <button
          type="button"
          onClick={() => setScope('paper')}
          className={`scope-button ${scope === 'paper' ? 'scope-button-active' : ''}`}
        >
          <BookOpen size={14} />
          当前论文
        </button>
        <button
          type="button"
          onClick={() => setScope('library')}
          className={`scope-button ${scope === 'library' ? 'scope-button-active' : ''}`}
        >
          <Library size={14} />
          全部文献库
        </button>
      </div>

      {selectedPaperId && (
        <div className="flex items-center gap-1.5 rounded-full border border-[var(--color-border)] bg-[var(--surface)] px-3 py-1.5 text-xs text-[var(--color-ink-soft)] shadow-sm">
          <span className="font-bold text-[var(--color-ink)]">论文 #{selectedPaperId}</span>
          <button
            type="button"
            onClick={() => setSelectedPaper(null)}
            className="rounded-full p-0.5 text-[var(--color-ink-mute)] hover:bg-[var(--color-primary-soft)] hover:text-[var(--color-ink)]"
            aria-label="取消选中当前论文"
          >
            <X size={13} />
          </button>
        </div>
      )}

      <ModelSelectorPill placement="bottom" />
    </>
  );

  const handleRunCase = (item: typeof researchCases[number]) => {
    if (item.scope === 'library' && scope !== 'library') {
      setScope('library');
    }
    void sendMessage(item.prompt);
  };

  const isEmpty = messages.length === 0;

  return (
    <div className="relative flex h-full flex-col">
      {/* Only render full top header bar during active conversation; in empty state keep canvas open like Qiewen */}
      {!isEmpty ? (
        <header className="chat-header">
          <div className="chat-header-inner">
            {scopeControls}

            {activeSessionTitle && (
              <div className="min-w-0 flex-1 px-2 text-sm font-semibold text-[var(--color-ink-soft)]">
                <span className="line-clamp-1">{activeSessionTitle}</span>
              </div>
            )}

            <div className="ml-auto flex items-center gap-1.5">
              <button
                type="button"
                onClick={clearMessages}
                className="secondary-button min-h-[36px] px-3.5 text-xs"
                title="新建问答"
              >
                <Plus size={14} />
                <span className="button-label">新对话</span>
              </button>

              <button
                type="button"
                onClick={toggleHistoryPanel}
                className={`icon-button h-9 w-9 ${showHistoryPanel ? 'border-[var(--fg)] bg-[var(--color-primary-soft)] text-[var(--color-primary)]' : ''}`}
                aria-label={showHistoryPanel ? '关闭历史会话' : '打开历史会话'}
                title="历史会话"
              >
                <History size={16} />
              </button>

              {activeSessionId && (
                <button
                  type="button"
                  onClick={toggleMemoryPanel}
                  className={`icon-button h-9 w-9 ${showMemoryPanel ? 'border-[var(--fg)] bg-[var(--color-primary-soft)] text-[var(--color-primary)]' : ''}`}
                  aria-label={showMemoryPanel ? '关闭会话记忆' : '打开会话记忆'}
                  title="会话记忆"
                >
                  <Brain size={16} />
                </button>
              )}

              <button
                type="button"
                onClick={toggleSearchPanel}
                className={`icon-button h-9 w-9 ${showSearchPanel ? 'border-[var(--fg)] bg-[var(--color-primary-soft)] text-[var(--color-primary)]' : ''}`}
                aria-label={showSearchPanel ? '关闭库内语义检索' : '打开库内语义检索'}
                title="库内语义检索"
              >
                {showSearchPanel ? <PanelRightClose size={16} /> : <PanelRightOpen size={16} />}
              </button>
            </div>
          </div>
        </header>
      ) : (
        <div className="absolute right-6 top-5 z-10 flex items-center gap-2">
          <button
            type="button"
            onClick={toggleHistoryPanel}
            className={`icon-button h-9 w-9 ${showHistoryPanel ? 'border-[var(--fg)] bg-[var(--color-primary-soft)] text-[var(--color-primary)]' : ''}`}
            aria-label={showHistoryPanel ? '关闭历史会话' : '打开历史会话'}
            title="历史会话"
          >
            <History size={16} />
          </button>
          <button
            type="button"
            onClick={toggleSearchPanel}
            className={`icon-button h-9 w-9 ${showSearchPanel ? 'border-[var(--fg)] bg-[var(--color-primary-soft)] text-[var(--color-primary)]' : ''}`}
            aria-label={showSearchPanel ? '关闭库内语义检索' : '打开库内语义检索'}
            title="库内语义检索"
          >
            {showSearchPanel ? <PanelRightClose size={16} /> : <PanelRightOpen size={16} />}
          </button>
        </div>
      )}

      <div className="min-h-0 flex flex-1">
        <div className="flex min-h-0 flex-1 flex-col">
          <div className="min-h-0 flex-1 overflow-y-auto px-6 sm:px-12">
            <div className={`mx-auto h-full ${isEmpty ? 'max-w-[1060px]' : 'max-w-[1120px]'}`}>
              {isEmpty ? (
                <div className="qiewen-chat-hero">
                  <h2 className="mb-8 text-center text-[30px] sm:text-[36px] font-extrabold tracking-tight text-[var(--color-ink)]">
                    你好，今天想执行什么科研任务
                  </h2>

                  <ChatInput
                    variant="hero"
                    onSend={sendMessage}
                    isLoading={isLoading}
                    toolbarLeft={scopeControls}
                  />

                  {/* Qiewen-style centered horizontal quick action pills */}
                  <div className="mt-5 flex flex-wrap items-center justify-center gap-2.5">
                    {quickPills.map((item) => {
                      const Icon = item.icon;
                      return (
                        <button
                          key={item.label}
                          type="button"
                          onClick={() => void sendMessage(item.prompt)}
                          className="inline-flex items-center gap-2 rounded-full border border-[var(--border)] bg-[var(--surface)] px-4 py-2 text-[13.5px] font-medium text-[var(--color-ink-soft)] shadow-2xs transition hover:-translate-y-0.5 hover:border-[var(--color-border-strong)] hover:text-[var(--color-ink)] hover:shadow-[var(--shadow-sm)]"
                        >
                          <Icon size={14} className="shrink-0" />
                          <span>{item.label}</span>
                        </button>
                      );
                    })}
                  </div>

                  {/* Qiewen-style 3-column visual case showcase */}
                  <div className="mt-12 w-full max-w-[1000px]">
                    <div className="mb-3.5 flex items-center justify-between px-1">
                      <span className="text-[14px] font-bold text-[var(--color-ink)]">研究案例</span>
                      <span className="text-xs text-[var(--color-ink-mute)]">点击任意模板即可基于本地文献启动分析</span>
                    </div>

                    <div className="grid gap-4 md:grid-cols-3">
                      {researchCases.map((c) => (
                        <button
                          key={c.title}
                          type="button"
                          onClick={() => handleRunCase(c)}
                          className="group flex flex-col overflow-hidden rounded-[16px] border border-[var(--border)] bg-[var(--surface)] text-left shadow-2xs transition hover:-translate-y-1 hover:border-[var(--color-border-strong)] hover:shadow-[var(--shadow-md)]"
                        >
                          {/* Monochrome schematic preview diagram (matching Qiewen case card visual) */}
                          <div className="flex h-[152px] w-full items-center gap-2.5 border-b border-[var(--border-soft)] bg-[var(--color-bg-mute)]/75 p-3.5">
                            <div className="flex h-full min-w-0 flex-1 flex-col justify-between rounded-[11px] border border-[var(--border)] bg-[var(--surface)] p-2.5 shadow-2xs">
                              <div className="flex items-center gap-1.5 text-[10.5px] font-semibold text-[var(--color-ink)]">
                                <FileText size={11} className="shrink-0 text-[var(--color-ink-mute)]" />
                                <span className="truncate">{c.docTitle}</span>
                              </div>
                              <div>
                                <div className="text-[9.5px] text-[var(--color-ink-mute)] mb-1">{c.sectionLabel}</div>
                                <div className="truncate rounded-[6px] bg-[var(--fg)] px-2 py-1 text-center text-[10.5px] font-bold text-[var(--accent-on)]">
                                  {c.highlightBadge}
                                </div>
                              </div>
                              <div className="grid grid-cols-2 gap-1">
                                <span className="truncate rounded-[5px] bg-[var(--color-bg-mute)] px-1.5 py-0.5 text-center text-[9.5px] font-medium text-[var(--color-ink-soft)]">
                                  {c.subChips[0]}
                                </span>
                                <span className="truncate rounded-[5px] bg-[var(--color-bg-mute)] px-1.5 py-0.5 text-center text-[9.5px] font-medium text-[var(--color-ink-soft)]">
                                  {c.subChips[1]}
                                </span>
                              </div>
                            </div>

                            <div className="flex w-[112px] shrink-0 flex-col justify-center gap-2">
                              {c.rightNodes.map((node) => (
                                <div
                                  key={node}
                                  className="truncate rounded-[8px] border border-[var(--border)] bg-[var(--surface)] px-2 py-1.5 text-[10px] font-medium text-[var(--color-ink-soft)] shadow-2xs"
                                >
                                  · {node}
                                </div>
                              ))}
                            </div>
                          </div>

                          {/* Card caption & category */}
                          <div className="flex flex-1 flex-col justify-between p-4">
                            <div className="flex items-start justify-between gap-2.5">
                              <p className="line-clamp-2 text-[14px] font-semibold leading-snug text-[var(--color-ink)]">
                                {c.title}
                              </p>
                              <ArrowUpRight
                                size={15}
                                className="mt-0.5 shrink-0 text-[var(--color-ink-mute)] transition group-hover:translate-x-0.5 group-hover:-translate-y-0.5 group-hover:text-[var(--color-ink)]"
                              />
                            </div>
                            <span className="mt-3 block text-[12px] font-medium text-[var(--color-ink-mute)]">
                              {c.category}
                            </span>
                          </div>
                        </button>
                      ))}
                    </div>
                  </div>
                </div>
              ) : (
                <div className="py-7">
                  {messages.map((msg) => (
                    <ChatMessage key={msg.id} message={msg} onSelectPaper={setSelectedPaper} />
                  ))}
                </div>
              )}
              <div ref={bottomRef} />
            </div>
          </div>

          {!isEmpty && (
            <ChatInput
              onSend={sendMessage}
              isLoading={isLoading}
              toolbarLeft={<ModelSelectorPill placement="top" />}
            />
          )}
        </div>

        {showHistoryPanel && (
          <aside className="flex w-[340px] shrink-0 flex-col border-l border-[var(--color-border)] bg-[var(--surface)]">
            <header className="flex items-center justify-between gap-3 border-b border-[var(--color-border)] px-4 py-3">
              <div className="min-w-0">
                <p className="eyebrow">HISTORY</p>
                <h2 className="line-clamp-1 text-sm font-bold text-[var(--color-ink)]">{historyTitle}</h2>
              </div>
              <button
                type="button"
                onClick={() => setShowHistoryPanel(false)}
                className="icon-button h-8 w-8"
                aria-label="关闭历史会话"
              >
                <X size={15} />
              </button>
            </header>

            <div className="min-h-0 flex-1 overflow-y-auto p-3">
              {isLoadingHistory && (
                <div className="flex items-center justify-center gap-2 py-10 text-sm text-[var(--color-ink-mute)]">
                  <Loader2 size={17} className="animate-spin" />
                  正在加载会话...
                </div>
              )}

              {!isLoadingHistory && historyError && (
                <div className="rounded-[var(--radius-sm)] border border-red-200 bg-red-50 px-3 py-4 text-sm font-semibold text-red-700">
                  {historyError}
                </div>
              )}

              {!isLoadingHistory && !historyError && historySessions.length === 0 && (
                <div className="rounded-[var(--radius-sm)] border border-[var(--color-border)] bg-[var(--color-primary-soft)] px-3 py-8 text-center text-sm text-[var(--color-ink-mute)]">
                  当前范围暂无历史会话。
                </div>
              )}

              {!isLoadingHistory && !historyError && historySessions.length > 0 && (
                <div className="space-y-2">
                  {historySessions.map((session) => {
                    const active = session.id === activeSessionId;
                    return (
                      <button
                        key={session.id}
                        type="button"
                        onClick={() => void openHistorySession(session)}
                        className={`w-full rounded-[var(--radius-sm)] border px-3 py-3 text-left transition ${
                          active
                            ? 'border-[var(--color-border-strong)] bg-[var(--color-primary-soft)]'
                            : 'border-[var(--color-border)] bg-[var(--surface)] hover:border-[var(--color-border-strong)] hover:bg-[var(--color-primary-soft)]'
                        }`}
                      >
                        <span className="line-clamp-2 text-sm font-bold text-[var(--color-ink)]">{session.title}</span>
                        <span className="mt-1 block text-xs text-[var(--color-ink-mute)]">
                          {session.scope === 'paper'
                            ? session.paperId
                              ? `论文 #${session.paperId}`
                              : '未指定单篇论文'
                            : '全部文献库'}
                        </span>
                        <span className="mt-1 block text-[11px] text-[var(--color-ink-mute)]">
                          {new Date(session.updatedAt).toLocaleString('zh-CN')}
                        </span>
                      </button>
                    );
                  })}
                </div>
              )}
            </div>
          </aside>
        )}

        {showSearchPanel && (
          <div className="w-[340px] shrink-0 border-l border-[var(--color-border)]">
            <SearchPanel onSelectPaper={setSelectedPaper} />
          </div>
        )}

        {showMemoryPanel && activeSessionId && (
          <MemoryPanel sessionId={activeSessionId} onClose={() => setShowMemoryPanel(false)} />
        )}
      </div>
    </div>
  );
}
