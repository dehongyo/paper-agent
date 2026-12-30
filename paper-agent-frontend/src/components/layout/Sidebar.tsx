import { useEffect, useState } from 'react';
import {
  ChevronDown,
  ChevronUp,
  ClipboardCheck,
  FilePenLine,
  KeyRound,
  Library,
  MessageCircle,
  MessageSquareText,
  PanelLeftClose,
  PanelLeftOpen,
  RotateCcw,
  Search,
} from 'lucide-react';
import type { View } from './Layout';
import { ThemeToggle } from './ThemeToggle';
import { getChatSessions } from '../../api/client';
import { useChatStore } from '../../store/chatStore';
import { useModelStore } from '../../store/modelStore';
import type { ChatSession } from '../../types';

interface Props {
  currentView: View;
  onNavigate: (view: View) => void;
}

const navItems: Array<{ view: View; label: string; icon: typeof MessageCircle }> = [
  { view: 'chat', label: '科研问答', icon: MessageCircle },
  { view: 'discovery', label: '学术搜索', icon: Search },
  { view: 'library', label: '文献知识库', icon: Library },
  { view: 'writing', label: '综述写作', icon: FilePenLine },
  { view: 'review', label: '论文评审', icon: ClipboardCheck },
];

const UUID_PREFIX_RE = /^[0-9a-f]{8}-[0-9a-f]{4}-/i;

function formatSessionTitle(session: ChatSession): string {
  const raw = (session.title || '').trim();
  if (!raw || UUID_PREFIX_RE.test(raw)) {
    return session.scope === 'library' ? `文献库问答 #${session.id}` : `论文精读问答 #${session.id}`;
  }
  return raw;
}

export function Sidebar({ currentView, onNavigate }: Props) {
  const [collapsed, setCollapsed] = useState(false);
  const [recentOpen, setRecentOpen] = useState(true);
  const [recentSessions, setRecentSessions] = useState<ChatSession[]>([]);

  const activeSessionId = useChatStore((s) => s.activeSessionId);
  const hasMessages = useChatStore((s) => s.messages.length > 0);
  const openSession = useChatStore((s) => s.openSession);
  const clearMessages = useChatStore((s) => s.clearMessages);
  const modelConfig = useModelStore((s) => s.config);
  const openModelModal = useModelStore((s) => s.openModal);
  const activeCustomProfile =
    modelConfig?.profiles?.find((p) => p.id === modelConfig.activeProfileId) ??
    modelConfig?.profiles?.find((p) => p.active) ??
    null;

  useEffect(() => {
    let cancelled = false;
    Promise.allSettled([
      getChatSessions({ scope: 'library' }),
      getChatSessions({ scope: 'paper' }),
    ]).then((results) => {
      if (cancelled) return;
      const merged = new Map<number, ChatSession>();
      for (const res of results) {
        if (res.status === 'fulfilled') {
          for (const s of res.value) merged.set(s.id, s);
        }
      }
      const sorted = Array.from(merged.values())
        .sort((a, b) => new Date(b.updatedAt).getTime() - new Date(a.updatedAt).getTime())
        .slice(0, 12);
      setRecentSessions(sorted);
    });
    return () => {
      cancelled = true;
    };
  }, [activeSessionId, currentView]);

  const handleSelectRecent = async (session: ChatSession) => {
    await openSession(session);
    onNavigate('chat');
  };

  return (
    <>
      <aside className={`desktop-sidebar ${collapsed ? 'is-collapsed' : ''}`}>
        {/* Brand header + collapse toggle (Qiewen top bar) */}
        <div className={`flex items-center ${collapsed ? 'flex-col gap-3' : 'justify-between gap-2 px-1.5'} mb-5`}>
          <button
            type="button"
            onClick={() => onNavigate('chat')}
            className="flex min-w-0 items-center gap-2.5 text-left"
            title="Paper Agent"
          >
            <div
              className="flex h-8 w-8 shrink-0 items-center justify-center rounded-[9px] bg-[var(--fg)] text-[var(--accent-on)] shadow-sm"
              style={{ fontFamily: 'var(--font-display)', fontSize: 14, fontWeight: 700, letterSpacing: '-0.02em' }}
            >
              PA
            </div>
            {!collapsed && (
              <span className="truncate text-[15.5px] font-extrabold tracking-tight text-[var(--color-ink)]">
                Paper Agent
              </span>
            )}
          </button>

          <button
            type="button"
            onClick={() => setCollapsed((prev) => !prev)}
            className="flex h-7 w-7 shrink-0 items-center justify-center rounded-lg text-[var(--color-ink-mute)] transition hover:bg-[var(--color-primary-soft)] hover:text-[var(--color-ink)]"
            aria-label={collapsed ? '展开侧边栏' : '收起侧边栏'}
            title={collapsed ? '展开侧边栏' : '收起侧边栏'}
          >
            {collapsed ? <PanelLeftOpen size={16} /> : <PanelLeftClose size={16} />}
          </button>
        </div>

        {/* Primary navigation (no standalone new-chat button; inline reset icon on 科研问答 like Qiewen Agent row) */}
        <nav className="space-y-1">
          {navItems.map((item) => {
            const Icon = item.icon;
            const active = currentView === item.view;
            const isChat = item.view === 'chat';

            return (
              <div key={item.view} className="relative flex items-center">
                <button
                  type="button"
                  onClick={() => onNavigate(item.view)}
                  title={collapsed ? item.label : undefined}
                  className={`sidebar-nav-button ${active ? 'sidebar-nav-button-active' : ''} ${
                    !collapsed && isChat && (active || hasMessages) ? 'pr-8' : ''
                  }`}
                >
                  <Icon size={17} className="sidebar-nav-icon" />
                  {!collapsed && (
                    <span className="sidebar-nav-copy">
                      <span className="block truncate text-[14px] font-semibold">{item.label}</span>
                    </span>
                  )}
                </button>

                {!collapsed && isChat && (active || hasMessages) && (
                  <button
                    type="button"
                    onClick={(e) => {
                      e.stopPropagation();
                      clearMessages();
                      onNavigate('chat');
                    }}
                    title="重置为新对话"
                    aria-label="重置为新对话"
                    className="absolute right-2 flex h-6 w-6 items-center justify-center rounded-md text-[var(--color-ink-mute)] transition hover:bg-[var(--color-primary-soft)] hover:text-[var(--color-ink)]"
                  >
                    <RotateCcw size={13} />
                  </button>
                )}
              </div>
            );
          })}
        </nav>

        {/* Recent conversations section (Qiewen "最近" block) */}
        {!collapsed && (
          <div className="mt-6 flex min-h-0 flex-1 flex-col border-t border-[var(--border)]/70 pt-4">
            <button
              type="button"
              onClick={() => setRecentOpen((prev) => !prev)}
              className="mb-2 flex w-full items-center justify-between px-2.5 py-1 text-[12px] font-semibold text-[var(--color-ink-mute)] transition hover:text-[var(--color-ink)]"
            >
              <span>最近</span>
              {recentOpen ? <ChevronUp size={13} /> : <ChevronDown size={13} />}
            </button>

            {recentOpen && (
              <div className="min-h-0 flex-1 space-y-1 overflow-y-auto pr-0.5">
                {recentSessions.length === 0 ? (
                  <p className="px-2.5 py-3 text-[12.5px] text-[var(--color-ink-mute)]">
                    暂无最近会话
                  </p>
                ) : (
                  recentSessions.map((session) => {
                    const isSessionActive = currentView === 'chat' && activeSessionId === session.id;
                    const displayTitle = formatSessionTitle(session);
                    return (
                      <button
                        key={session.id}
                        type="button"
                        onClick={() => void handleSelectRecent(session)}
                        title={displayTitle}
                        className={`sidebar-recent-item ${isSessionActive ? 'sidebar-recent-item-active' : ''}`}
                      >
                        <MessageSquareText size={13.5} className="shrink-0 opacity-65" />
                        <span className="truncate">{displayTitle}</span>
                      </button>
                    );
                  })
                )}
              </div>
            )}
          </div>
        )}

        {/* Footer utilities */}
        <div className={`mt-auto border-t border-[var(--border)]/70 pt-3 space-y-1 ${collapsed ? 'flex flex-col items-center' : ''}`}>
          {collapsed ? (
            <button
              type="button"
              onClick={() => openModelModal(false)}
              className="icon-button h-9 w-9"
              aria-label="模型与 API Key 配置"
              title={`模型配置 (${activeCustomProfile?.chatModel || '未配置'})`}
            >
              <KeyRound size={16} />
            </button>
          ) : (
            <button
              type="button"
              onClick={() => openModelModal(false)}
              className="sidebar-nav-button text-xs font-medium justify-between"
              title="配置 API Key 与对话模型"
            >
              <span className="flex min-w-0 items-center gap-2.5">
                <KeyRound size={16} className="sidebar-nav-icon" />
                <span className="shrink-0 font-semibold text-[var(--color-ink)]">模型配置</span>
              </span>
              <span className="max-w-[96px] truncate rounded-md border border-[var(--border)] bg-[var(--surface)] px-1.5 py-0.5 font-mono text-[10.5px] text-[var(--color-ink-mute)]">
                {activeCustomProfile ? activeCustomProfile.chatModel : '未配置'}
              </span>
            </button>
          )}
          <ThemeToggle showLabel={!collapsed} />
        </div>
      </aside>

      <nav className="mobile-tabbar">
        {navItems.map((item) => {
          const Icon = item.icon;
          const active = currentView === item.view;
          return (
            <button
              key={item.view}
              type="button"
              onClick={() => onNavigate(item.view)}
              className={`mobile-tab-button flex flex-col items-center gap-1 rounded-[var(--radius-sm)] px-1.5 py-2 text-[11px] font-semibold transition ${
                active ? 'bg-[var(--color-primary-soft)] text-[var(--color-primary)]' : 'text-[var(--color-ink-mute)]'
              }`}
            >
              <Icon size={17} />
              <span className="mobile-tab-label">{item.label}</span>
            </button>
          );
        })}
      </nav>
    </>
  );
}
