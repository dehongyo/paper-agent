import { useEffect, useRef, useState } from 'react';
import { Check, ChevronDown, Cpu, Layers, Loader2, Plus, SlidersHorizontal } from 'lucide-react';
import { useModelStore } from '../../store/modelStore';

interface Props {
  placement?: 'top' | 'bottom';
}

function getProviderShortTag(baseUrl: string): string {
  const lower = (baseUrl || '').toLowerCase();
  if (lower.includes('maas.aliyuncs.com')) return '百炼空间';
  if (lower.includes('dashscope.aliyuncs.com')) return '百炼公有云';
  if (lower.includes('deepseek.com')) return 'DeepSeek';
  if (lower.includes('siliconflow')) return '硅基流动';
  if (lower.includes('openai.com')) return 'OpenAI';
  try {
    return new URL(baseUrl).hostname.replace(/^www\./, '');
  } catch {
    return '自定义';
  }
}

export function ModelSelectorPill({ placement = 'top' }: Props) {
  const { config, switchingProfileId, openModal, activateProfile, fetchConfig } = useModelStore();
  const [open, setOpen] = useState(false);
  const [switchError, setSwitchError] = useState<string | null>(null);
  const containerRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!open) return;
    void fetchConfig();
    const handleOutside = (e: MouseEvent) => {
      if (containerRef.current && !containerRef.current.contains(e.target as Node)) {
        setOpen(false);
      }
    };
    const handleEsc = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setOpen(false);
    };
    document.addEventListener('mousedown', handleOutside);
    document.addEventListener('keydown', handleEsc);
    return () => {
      document.removeEventListener('mousedown', handleOutside);
      document.removeEventListener('keydown', handleEsc);
    };
  }, [open, fetchConfig]);

  const handleSelect = async (profileId: string) => {
    setSwitchError(null);
    try {
      await activateProfile(profileId);
      setOpen(false);
    } catch (err) {
      setSwitchError(err instanceof Error ? err.message : '切换失败');
    }
  };

  const profiles = config?.profiles ?? [];
  const activeProfile = profiles.find((p) => p.id === config?.activeProfileId) ?? profiles.find((p) => p.active) ?? null;
  const displayLabel = activeProfile ? activeProfile.chatModel : '未配置模型';
  const activeAlias =
    activeProfile && activeProfile.name && activeProfile.name !== activeProfile.chatModel
      ? activeProfile.name
      : null;

  return (
    <div ref={containerRef} className="relative inline-block">
      <button
        type="button"
        onClick={() => {
          if (profiles.length === 0) {
            openModal(true);
          } else {
            setOpen((prev) => !prev);
          }
        }}
        title={profiles.length === 0 ? '点击添加模型与 API Key' : '点击切换已保存的模型配置'}
        className={`inline-flex min-h-[34px] items-center gap-1.5 rounded-full border px-3 py-1 text-xs font-semibold transition ${
          open
            ? 'border-[var(--fg)] bg-[var(--color-bg-mute)] text-[var(--color-ink)]'
            : profiles.length === 0
              ? 'border-dashed border-[var(--color-border-strong)] bg-[var(--surface)] text-[var(--color-ink)] hover:border-[var(--fg)]'
              : 'border-[var(--color-border)] bg-[var(--surface)] text-[var(--color-ink-soft)] hover:border-[var(--color-border-strong)] hover:text-[var(--color-ink)]'
        }`}
      >
        {switchingProfileId ? (
          <Loader2 size={13.5} className="shrink-0 animate-spin" />
        ) : (
          <Cpu size={13.5} className="shrink-0" />
        )}
        <span className="max-w-[170px] truncate font-mono text-[12px]">
          {displayLabel}
        </span>
        {activeAlias && (
          <span className="hidden sm:inline max-w-[96px] truncate text-[11px] font-medium text-[var(--color-ink-mute)]">
            · {activeAlias}
          </span>
        )}
        <ChevronDown
          size={12.5}
          className={`shrink-0 opacity-65 transition-transform duration-150 ${open ? 'rotate-180' : ''}`}
        />
      </button>

      {open && (
        <div
          className={`absolute left-0 z-50 w-[332px] rounded-[18px] border border-[var(--color-border)] bg-[var(--surface)] p-2 shadow-[var(--shadow-lg)] ${
            placement === 'top' ? 'bottom-full mb-2.5' : 'top-full mt-2.5'
          }`}
        >
          <div className="flex items-center justify-between px-2.5 py-1.5">
            <span className="text-[11.5px] font-bold tracking-wide text-[var(--color-ink-mute)]">
              选择已保存模型
            </span>
            <span className="rounded-full bg-[var(--color-bg-mute)] px-2 py-0.5 text-[10.5px] font-semibold text-[var(--color-ink-soft)]">
              共 {profiles.length} 套
            </span>
          </div>

          <div className="mt-1 max-h-[280px] space-y-1 overflow-y-auto px-0.5">
            {profiles.map((p) => {
              const isSelected = activeProfile?.id === p.id;
              const isSwitching = switchingProfileId === p.id;
              return (
                <button
                  key={p.id}
                  type="button"
                  onClick={() => void handleSelect(p.id)}
                  disabled={Boolean(switchingProfileId)}
                  className={`flex w-full items-center justify-between gap-2.5 rounded-[12px] border px-3 py-2.5 text-left transition ${
                    isSelected
                      ? 'border-[var(--fg)] bg-[var(--color-bg-mute)]/75 text-[var(--color-ink)]'
                      : 'border-transparent text-[var(--color-ink-soft)] hover:border-[var(--color-border)] hover:bg-[var(--color-bg-mute)]/50 hover:text-[var(--color-ink)]'
                  }`}
                >
                  <div className="min-w-0 flex-1">
                    <div className="flex items-center gap-2">
                      <span
                        className={`h-2 w-2 shrink-0 rounded-full ${
                          isSelected ? 'bg-[var(--fg)]' : 'border border-[var(--color-border-strong)] bg-transparent'
                        }`}
                      />
                      <span className="truncate text-[13px] font-bold text-[var(--color-ink)]">
                        {p.name}
                      </span>
                      {p.customEmbedding && (
                        <span className="inline-flex shrink-0 items-center gap-0.5 rounded bg-[var(--surface)] px-1.5 py-0.5 text-[10px] font-medium text-[var(--color-ink-mute)] ring-1 ring-[var(--color-border)]">
                          <Layers size={9.5} />
                          向量
                        </span>
                      )}
                    </div>
                    <div className="mt-1 flex items-center gap-1.5 pl-4 text-[11px] text-[var(--color-ink-mute)]">
                      <span className="truncate font-mono">{p.chatModel}</span>
                      <span>·</span>
                      <span className="shrink-0">{getProviderShortTag(p.baseUrl)}</span>
                    </div>
                  </div>

                  <div className="shrink-0">
                    {isSwitching ? (
                      <Loader2 size={14} className="animate-spin text-[var(--color-ink)]" />
                    ) : isSelected ? (
                      <span className="inline-flex h-5 w-5 items-center justify-center rounded-full bg-[var(--fg)] text-[var(--accent-on)]">
                        <Check size={12} />
                      </span>
                    ) : null}
                  </div>
                </button>
              );
            })}
          </div>

          {switchError && (
            <div className="mx-1 mt-1.5 rounded-lg bg-red-50 px-2.5 py-1.5 text-[11px] font-medium text-red-600">
              {switchError}
            </div>
          )}

          <div className="mt-2 grid grid-cols-2 gap-1.5 border-t border-[var(--border-soft)] pt-2">
            <button
              type="button"
              onClick={() => {
                setOpen(false);
                openModal(true);
              }}
              className="flex items-center justify-center gap-1.5 rounded-[10px] bg-[var(--fg)] px-2.5 py-2 text-xs font-semibold text-[var(--accent-on)] transition hover:opacity-90"
            >
              <Plus size={13.5} />
              <span>新增配置</span>
            </button>
            <button
              type="button"
              onClick={() => {
                setOpen(false);
                openModal(false);
              }}
              className="flex items-center justify-center gap-1.5 rounded-[10px] border border-[var(--color-border)] bg-[var(--surface)] px-2.5 py-2 text-xs font-semibold text-[var(--color-ink)] transition hover:bg-[var(--color-bg-mute)]"
            >
              <SlidersHorizontal size={13} />
              <span>管理配置</span>
            </button>
          </div>
        </div>
      )}
    </div>
  );
}
