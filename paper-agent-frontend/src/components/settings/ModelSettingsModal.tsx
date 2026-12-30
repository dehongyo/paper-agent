import { useEffect, useMemo, useState } from 'react';
import {
  AlertCircle,
  Check,
  CopyPlus,
  Cpu,
  Database,
  Eye,
  EyeOff,
  KeyRound,
  Layers,
  Loader2,
  Plus,
  Save,
  Sparkles,
  Trash2,
  Wifi,
  X,
} from 'lucide-react';
import {
  createModelProfile,
  deleteModelProfile,
  testModelConnection,
  updateModelProfile,
} from '../../api/client';
import { useModelStore } from '../../store/modelStore';
import type { ModelProfileSummary, ModelTestResponse } from '../../types';

interface ProviderPreset {
  id: string;
  label: string;
  shortLabel: string;
  baseUrl: string;
  models: string[];
  embeddingModels: string[];
  hint: string;
}

const PRESETS: ProviderPreset[] = [
  {
    id: 'dashscope',
    label: '阿里云百炼',
    shortLabel: '百炼公有云',
    baseUrl: 'https://dashscope.aliyuncs.com/compatible-mode/v1',
    models: ['qwen-plus', 'qwen-max', 'qwen-turbo', 'qwen3-235b-a22b', 'deepseek-v3', 'deepseek-r1'],
    embeddingModels: ['text-embedding-v4', 'text-embedding-v3'],
    hint: '阿里云百炼公有云 OpenAI 兼容接口（密钥以 sk- 开头）',
  },
  {
    id: 'bailian-ws',
    label: '百炼业务空间',
    shortLabel: '百炼空间',
    baseUrl: 'https://ws-your-space.cn-beijing.maas.aliyuncs.com/compatible-mode/v1',
    models: ['qwen4-max', 'qwen3.8-plus', 'qwen3.8-flash', 'qwen3.7-plus', 'deepseek-v4.1-flash'],
    embeddingModels: ['text-embedding-v4', 'text-embedding-v3'],
    hint: '阿里云百炼专属子空间域名（https://ws-<空间ID>.cn-beijing.maas.aliyuncs.com/compatible-mode/v1）',
  },
  {
    id: 'deepseek',
    label: 'DeepSeek',
    shortLabel: 'DeepSeek',
    baseUrl: 'https://api.deepseek.com/v1',
    models: ['deepseek-chat', 'deepseek-reasoner'],
    embeddingModels: ['text-embedding-v4'],
    hint: 'DeepSeek 官方接口；若需文献入库向量化，可在下方开启独立向量模型并填入百炼 Embedding Key',
  },
  {
    id: 'siliconflow',
    label: '硅基流动',
    shortLabel: '硅基流动',
    baseUrl: 'https://api.siliconflow.cn/v1',
    models: ['Qwen/Qwen2.5-72B-Instruct', 'deepseek-ai/DeepSeek-V3', 'deepseek-ai/DeepSeek-R1'],
    embeddingModels: ['BAAI/bge-m3', 'BAAI/bge-large-zh-v1.5'],
    hint: 'SiliconFlow OpenAI 兼容协议接口',
  },
  {
    id: 'openai',
    label: 'OpenAI / 自定义',
    shortLabel: '自定义',
    baseUrl: 'https://api.openai.com/v1',
    models: ['gpt-4o-mini', 'gpt-4o', 'o3-mini'],
    embeddingModels: ['text-embedding-3-small', 'text-embedding-3-large'],
    hint: '支持任意兼容 OpenAI /v1/chat/completions 协议的服务商或自建网关',
  },
];

function getProviderLabel(baseUrl: string): string {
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

export function ModelSettingsModal() {
  const {
    config,
    isModalOpen,
    openInCreateMode,
    closeModal,
    fetchConfig,
    setConfig,
    activateProfile,
    switchingProfileId,
  } = useModelStore();

  // null = creating a brand-new profile; string = editing an existing profile by ID
  const [editingId, setEditingId] = useState<string | null>(null);
  const [initializedForOpen, setInitializedForOpen] = useState(false);

  const [name, setName] = useState('');
  const [baseUrl, setBaseUrl] = useState('https://dashscope.aliyuncs.com/compatible-mode/v1');
  const [apiKey, setApiKey] = useState('');
  const [showApiKey, setShowApiKey] = useState(false);
  const [chatModel, setChatModel] = useState('qwen-plus');
  const [temperature, setTemperature] = useState(0.7);

  const [customEmbedding, setCustomEmbedding] = useState(false);
  const [embeddingBaseUrl, setEmbeddingBaseUrl] = useState('');
  const [embeddingApiKey, setEmbeddingApiKey] = useState('');
  const [embeddingModel, setEmbeddingModel] = useState('text-embedding-v4');

  const [isTesting, setIsTesting] = useState(false);
  const [isSaving, setIsSaving] = useState(false);
  const [isDeleting, setIsDeleting] = useState(false);
  const [testResult, setTestResult] = useState<ModelTestResponse | null>(null);
  const [error, setError] = useState<string | null>(null);
  const [toast, setToast] = useState<string | null>(null);

  const profiles = config?.profiles ?? [];
  const editingProfile: ModelProfileSummary | null = useMemo(
    () => (editingId ? profiles.find((p) => p.id === editingId) ?? null : null),
    [editingId, profiles]
  );

  const populateFormFromProfile = (p: ModelProfileSummary) => {
    setEditingId(p.id);
    setName(p.name);
    setBaseUrl(p.baseUrl);
    setApiKey('');
    setShowApiKey(false);
    setChatModel(p.chatModel);
    setTemperature(p.temperature ?? 0.7);
    setCustomEmbedding(Boolean(p.customEmbedding));
    setEmbeddingBaseUrl(p.embeddingBaseUrl || p.baseUrl);
    setEmbeddingApiKey('');
    setEmbeddingModel(p.embeddingModel || 'text-embedding-v4');
    setTestResult(null);
    setError(null);
    setToast(null);
  };

  const startNewProfile = () => {
    setEditingId(null);
    setName('');
    setBaseUrl('https://dashscope.aliyuncs.com/compatible-mode/v1');
    setApiKey('');
    setShowApiKey(false);
    setChatModel('qwen-plus');
    setTemperature(0.7);
    setCustomEmbedding(false);
    setEmbeddingBaseUrl('');
    setEmbeddingApiKey('');
    setEmbeddingModel('text-embedding-v4');
    setTestResult(null);
    setError(null);
    setToast(null);
  };

  useEffect(() => {
    if (!isModalOpen) {
      setInitializedForOpen(false);
      return;
    }
    void fetchConfig();
  }, [isModalOpen, fetchConfig]);

  useEffect(() => {
    if (!isModalOpen || !config || initializedForOpen) return;
    setInitializedForOpen(true);

    if (openInCreateMode || config.profiles.length === 0) {
      startNewProfile();
      return;
    }

    const activeCustom =
      config.profiles.find((p) => p.id === config.activeProfileId) ??
      config.profiles.find((p) => p.active) ??
      config.profiles[0];
    if (activeCustom) {
      populateFormFromProfile(activeCustom);
    } else {
      startNewProfile();
    }
  }, [isModalOpen, config, initializedForOpen, openInCreateMode]);

  const activePreset = useMemo(() => {
    const trimmed = baseUrl.trim().toLowerCase();
    if (trimmed.includes('maas.aliyuncs.com')) return PRESETS[1];
    const matched = PRESETS.find((p) => trimmed.startsWith(p.baseUrl.toLowerCase()));
    return matched ?? PRESETS[4];
  }, [baseUrl]);

  if (!isModalOpen) return null;

  const applyPreset = (preset: ProviderPreset) => {
    if (!(preset.id === 'bailian-ws' && baseUrl.toLowerCase().includes('maas.aliyuncs.com'))) {
      setBaseUrl(preset.baseUrl);
    }
    if (preset.models.length > 0 && !preset.models.includes(chatModel.trim())) {
      const nextModel = preset.models[0];
      setChatModel(nextModel);
      if (!editingId && !name.trim()) {
        setName(`${preset.shortLabel} · ${nextModel}`);
      }
    }
    setTestResult(null);
    setError(null);
  };

  const handleTest = async () => {
    if (!baseUrl.trim() || !chatModel.trim()) {
      setError('请先填写 API Base URL 和对话模型 ID');
      return;
    }
    setIsTesting(true);
    setError(null);
    setTestResult(null);
    try {
      const res = await testModelConnection({
        profileId: editingId,
        baseUrl: baseUrl.trim(),
        apiKey: apiKey.trim() || undefined,
        chatModel: chatModel.trim(),
        customEmbedding,
        embeddingBaseUrl: customEmbedding ? embeddingBaseUrl.trim() : undefined,
        embeddingApiKey: customEmbedding && embeddingApiKey.trim() ? embeddingApiKey.trim() : undefined,
        embeddingModel: customEmbedding ? embeddingModel.trim() : undefined,
      });
      setTestResult(res);
    } catch (err) {
      setError(err instanceof Error ? err.message : '连接测试请求失败');
    } finally {
      setIsTesting(false);
    }
  };

  const handleCreateNew = async (shouldActivate: boolean, cloneFromId?: string | null) => {
    if (!baseUrl.trim()) {
      setError('请填写 API Base URL');
      return;
    }
    if (!chatModel.trim()) {
      setError('请填写对话模型 ID');
      return;
    }
    const sourceProfile = cloneFromId ? profiles.find((p) => p.id === cloneFromId) : null;
    if (!apiKey.trim() && !sourceProfile?.hasApiKey) {
      setError('请输入有效的 API Key');
      return;
    }

    let effectiveName = name.trim() || `${activePreset.shortLabel} · ${chatModel.trim()}`;
    if (sourceProfile && effectiveName === sourceProfile.name) {
      effectiveName =
        chatModel.trim() !== sourceProfile.chatModel
          ? `${activePreset.shortLabel} · ${chatModel.trim()}`
          : `${effectiveName} (副本)`;
    }

    setIsSaving(true);
    setError(null);
    setToast(null);
    try {
      const updated = await createModelProfile({
        id: cloneFromId ?? null,
        name: effectiveName,
        baseUrl: baseUrl.trim(),
        apiKey: apiKey.trim() || undefined,
        chatModel: chatModel.trim(),
        temperature,
        customEmbedding,
        embeddingBaseUrl: customEmbedding ? embeddingBaseUrl.trim() : undefined,
        embeddingApiKey: customEmbedding && embeddingApiKey.trim() ? embeddingApiKey.trim() : undefined,
        embeddingModel: customEmbedding ? embeddingModel.trim() : undefined,
        activate: shouldActivate,
      });
      setConfig(updated);

      const created =
        [...updated.profiles]
          .reverse()
          .find((p) => p.name === effectiveName && p.chatModel === chatModel.trim()) ??
        updated.profiles[updated.profiles.length - 1];
      if (created) {
        populateFormFromProfile(created);
      }

      setToast(
        shouldActivate
          ? `已新增并切换为「${effectiveName}」（共 ${updated.profiles.length} 套配置）`
          : `已新增方案「${effectiveName}」（共 ${updated.profiles.length} 套配置）`
      );
      window.setTimeout(() => setToast(null), 2800);
    } catch (err) {
      setError(err instanceof Error ? err.message : '新增配置失败');
    } finally {
      setIsSaving(false);
    }
  };

  const handleUpdateExisting = async () => {
    if (!editingId || !editingProfile) return;
    if (!baseUrl.trim()) {
      setError('请填写 API Base URL');
      return;
    }
    if (!chatModel.trim()) {
      setError('请填写对话模型 ID');
      return;
    }
    if (!apiKey.trim() && !editingProfile.hasApiKey) {
      setError('请输入有效的 API Key');
      return;
    }

    const effectiveName = name.trim() || `${activePreset.shortLabel} · ${chatModel.trim()}`;
    const keepActive = config?.activeProfileId === editingId;

    setIsSaving(true);
    setError(null);
    setToast(null);
    try {
      const updated = await updateModelProfile(editingId, {
        id: editingId,
        name: effectiveName,
        baseUrl: baseUrl.trim(),
        apiKey: apiKey.trim() || undefined,
        chatModel: chatModel.trim(),
        temperature,
        customEmbedding,
        embeddingBaseUrl: customEmbedding ? embeddingBaseUrl.trim() : undefined,
        embeddingApiKey: customEmbedding && embeddingApiKey.trim() ? embeddingApiKey.trim() : undefined,
        embeddingModel: customEmbedding ? embeddingModel.trim() : undefined,
        activate: keepActive,
      });
      setConfig(updated);

      const refreshed = updated.profiles.find((p) => p.id === editingId);
      if (refreshed) {
        populateFormFromProfile(refreshed);
      }

      setToast(`已更新方案「${effectiveName}」`);
      window.setTimeout(() => setToast(null), 2600);
    } catch (err) {
      setError(err instanceof Error ? err.message : '更新配置失败');
    } finally {
      setIsSaving(false);
    }
  };

  const handleDelete = async (profileId: string, profileName: string) => {
    if (!window.confirm(`确定删除模型配置「${profileName}」吗？`)) return;
    setIsDeleting(true);
    setError(null);
    try {
      const updated = await deleteModelProfile(profileId);
      setConfig(updated);
      if (editingId === profileId) {
        const nextActive = updated.profiles.find((p) => p.id === updated.activeProfileId) ?? updated.profiles[0];
        if (nextActive) populateFormFromProfile(nextActive);
        else startNewProfile();
      }
      setToast(`已删除配置「${profileName}」`);
      window.setTimeout(() => setToast(null), 2200);
    } catch (err) {
      setError(err instanceof Error ? err.message : '删除配置失败');
    } finally {
      setIsDeleting(false);
    }
  };

  const handleQuickActivate = async (profileId: string, label: string) => {
    setError(null);
    try {
      await activateProfile(profileId);
      setToast(`已切换当前对话模型为「${label}」`);
      window.setTimeout(() => setToast(null), 2000);
    } catch (err) {
      setError(err instanceof Error ? err.message : '切换失败');
    }
  };

  const isEditingActive = Boolean(editingId && config?.activeProfileId === editingId);

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center backdrop-overlay bg-black/40 p-4 backdrop-blur-xs"
      onClick={closeModal}
    >
      <div
        className="surface-solid modal-dialog flex h-[min(89vh,760px)] w-full max-w-[980px] flex-col overflow-hidden rounded-[22px] border border-[var(--color-border)] bg-[var(--surface)] shadow-[var(--shadow-lg)] md:flex-row"
        onClick={(e) => e.stopPropagation()}
      >
        {/* ═════════ Left Pane: Saved Profiles Rail ═════════ */}
        <aside className="flex w-full shrink-0 flex-col border-b border-[var(--color-border)] bg-[var(--surface-warm)]/90 md:w-[296px] md:border-b-0 md:border-r">
          <div className="flex items-center justify-between gap-2 border-b border-[var(--border-soft)] px-4.5 py-4">
            <div className="min-w-0">
              <div className="flex items-center gap-1.5">
                <Sparkles size={15} className="shrink-0 text-[var(--color-ink)]" />
                <h2 className="truncate text-[15px] font-extrabold tracking-tight text-[var(--color-ink)]">
                  模型配置中心
                </h2>
                {profiles.length > 0 && (
                  <span className="rounded-full bg-[var(--color-bg-mute)] px-2 py-0.5 text-[10.5px] font-bold text-[var(--color-ink-soft)]">
                    {profiles.length}
                  </span>
                )}
              </div>
              <p className="mt-0.5 text-[11px] text-[var(--color-ink-mute)]">
                管理多套 API 方案，支持对话框随时切换
              </p>
            </div>
            <button
              type="button"
              onClick={startNewProfile}
              className={`inline-flex h-8 shrink-0 items-center gap-1 rounded-full px-3 text-xs font-semibold transition ${
                editingId === null
                  ? 'border border-[var(--fg)] bg-[var(--surface)] text-[var(--color-ink)]'
                  : 'bg-[var(--fg)] text-[var(--accent-on)] shadow-xs hover:opacity-90'
              }`}
            >
              <Plus size={13.5} />
              <span>新增</span>
            </button>
          </div>

          {/* Saved custom profiles + explicit "Add New" card */}
          <div className="flex-1 overflow-y-auto p-3 space-y-2.5">
            {profiles.map((p) => {
              const isSelected = editingId === p.id;
              const isActive = config?.activeProfileId === p.id || p.active;
              const isSwitching = switchingProfileId === p.id;

              return (
                <div
                  key={p.id}
                  role="button"
                  tabIndex={0}
                  onClick={() => populateFormFromProfile(p)}
                  onKeyDown={(e) => {
                    if (e.key === 'Enter' || e.key === ' ') {
                      e.preventDefault();
                      populateFormFromProfile(p);
                    }
                  }}
                  className={`group relative cursor-pointer rounded-[14px] border p-3.5 transition ${
                    isSelected
                      ? 'border-[var(--fg)] bg-[var(--surface)] shadow-[var(--shadow-sm)]'
                      : 'border-[var(--color-border)] bg-[var(--surface)]/70 hover:border-[var(--color-border-strong)] hover:bg-[var(--surface)]'
                  }`}
                >
                  <div className="flex items-start justify-between gap-2">
                    <div className="flex min-w-0 items-center gap-2">
                      <span
                        className={`h-2 w-2 shrink-0 rounded-full ${
                          isActive ? 'bg-[var(--fg)]' : 'border border-[var(--color-border-strong)] bg-transparent'
                        }`}
                      />
                      <span className="truncate text-[13.5px] font-bold text-[var(--color-ink)]">
                        {p.name}
                      </span>
                    </div>

                    <div className="flex shrink-0 items-center gap-1">
                      {isActive ? (
                        <span className="rounded-full bg-[var(--fg)] px-2.5 py-0.5 text-[10px] font-semibold text-[var(--accent-on)]">
                          当前使用
                        </span>
                      ) : (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            void handleQuickActivate(p.id, p.name);
                          }}
                          disabled={Boolean(switchingProfileId)}
                          className="rounded-full border border-[var(--color-border-strong)]/80 bg-[var(--surface)] px-2.5 py-0.5 text-[10.5px] font-semibold text-[var(--color-ink-soft)] transition hover:border-[var(--fg)] hover:bg-[var(--fg)] hover:text-[var(--accent-on)]"
                        >
                          {isSwitching ? '切换中…' : '启用'}
                        </button>
                      )}
                    </div>
                  </div>

                  <div className="mt-2 flex items-center gap-1.5 pl-4 text-[11.5px] text-[var(--color-ink-soft)]">
                    <span className="truncate rounded bg-[var(--color-bg-mute)] px-1.5 py-0.5 font-mono text-[11px] font-medium text-[var(--color-ink)]">
                      {p.chatModel}
                    </span>
                    <span className="text-[var(--color-ink-mute)]">·</span>
                    <span className="shrink-0 text-[11px] text-[var(--color-ink-mute)]">
                      {getProviderLabel(p.baseUrl)}
                    </span>
                  </div>

                  <div className="mt-2 flex items-center justify-between gap-2 pl-4">
                    <span className="truncate font-mono text-[10.5px] text-[var(--color-ink-mute)]">
                      {p.maskedApiKey || '未设置 Key'}
                    </span>
                    <div className="flex shrink-0 items-center gap-1.5">
                      {p.customEmbedding && (
                        <span className="inline-flex items-center gap-0.5 rounded bg-[var(--color-bg-mute)] px-1.5 py-0.5 text-[10px] font-medium text-[var(--color-ink-soft)]">
                          <Layers size={9.5} />
                          向量
                        </span>
                      )}
                      <button
                        type="button"
                        onClick={(e) => {
                          e.stopPropagation();
                          void handleDelete(p.id, p.name);
                        }}
                        disabled={isDeleting}
                        title={`删除「${p.name}」`}
                        aria-label={`删除 ${p.name}`}
                        className="rounded p-1 text-[var(--color-ink-mute)] opacity-0 transition hover:bg-[var(--color-bg-mute)] hover:text-[var(--color-ink)] group-hover:opacity-100"
                      >
                        <Trash2 size={12} />
                      </button>
                    </div>
                  </div>
                </div>
              );
            })}

            {/* Always-visible Add New Profile Card */}
            <button
              type="button"
              onClick={startNewProfile}
              className={`flex w-full items-center justify-center gap-2 rounded-[14px] border border-dashed px-3.5 py-3.5 text-xs font-semibold transition ${
                editingId === null
                  ? 'border-[var(--fg)] bg-[var(--surface)] text-[var(--color-ink)] shadow-[var(--shadow-sm)]'
                  : 'border-[var(--color-border-strong)]/70 bg-[var(--surface)]/45 text-[var(--color-ink-soft)] hover:border-[var(--fg)] hover:bg-[var(--surface)] hover:text-[var(--color-ink)]'
              }`}
            >
              <Plus size={14} />
              <span>{editingId === null ? '正在填写新配置方案…' : '新增一套模型配置'}</span>
            </button>
          </div>

          {/* Persistence status note (replaces removed dead System Default card) */}
          <div className="border-t border-[var(--border-soft)] px-4 py-3">
            <div className="flex items-start gap-2 text-[11px] leading-relaxed text-[var(--color-ink-mute)]">
              <Database size={13} className="mt-0.5 shrink-0 text-[var(--color-ink-soft)]" />
              <span>配置持久保存于本地 PostgreSQL 数据库，重启后端服务自动恢复。</span>
            </div>
          </div>
        </aside>

        {/* ═════════ Right Pane: Editorial Profile Editor ═════════ */}
        <section className="flex min-h-0 flex-1 flex-col bg-[var(--surface)]">
          {/* Top header */}
          <header className="flex items-center justify-between gap-3 border-b border-[var(--border-soft)] px-7 py-4">
            <div className="min-w-0">
              <p className="eyebrow">
                {editingProfile ? 'EDIT SAVED PROFILE' : 'CREATE NEW PROFILE'}
              </p>
              <div className="mt-0.5 flex flex-wrap items-center gap-2.5">
                <h3 className="truncate text-[18px] font-extrabold tracking-tight text-[var(--color-ink)]">
                  {editingProfile ? editingProfile.name : '新增模型配置方案'}
                </h3>
                {editingProfile ? (
                  isEditingActive ? (
                    <span className="inline-flex items-center gap-1 rounded-full border border-[var(--fg)] bg-[var(--fg)] px-2.5 py-0.5 text-[10.5px] font-semibold text-[var(--accent-on)]">
                      <Check size={10.5} />
                      当前使用中
                    </span>
                  ) : (
                    <button
                      type="button"
                      onClick={() => void handleQuickActivate(editingProfile.id, editingProfile.name)}
                      disabled={Boolean(switchingProfileId)}
                      className="rounded-full border border-[var(--color-border-strong)] px-2.5 py-0.5 text-[11px] font-semibold text-[var(--color-ink)] transition hover:bg-[var(--fg)] hover:text-[var(--accent-on)]"
                    >
                      设为当前模型
                    </button>
                  )
                ) : (
                  <span className="rounded-full border border-[var(--color-border)] bg-[var(--color-bg-mute)] px-2.5 py-0.5 text-[10.5px] font-semibold text-[var(--color-ink-soft)]">
                    独立新增 · 不覆盖已有配置
                  </span>
                )}
              </div>
            </div>

            <div className="flex shrink-0 items-center gap-2">
              {editingProfile && (
                <button
                  type="button"
                  onClick={startNewProfile}
                  className="hidden sm:inline-flex h-8 items-center gap-1 rounded-full border border-[var(--color-border)] bg-[var(--surface)] px-3 text-xs font-semibold text-[var(--color-ink-soft)] transition hover:border-[var(--fg)] hover:text-[var(--color-ink)]"
                >
                  <Plus size={13} />
                  <span>新建空白方案</span>
                </button>
              )}
              <button
                type="button"
                onClick={closeModal}
                className="icon-button h-9 w-9 shrink-0"
                aria-label="关闭模型配置中心"
              >
                <X size={16} />
              </button>
            </div>
          </header>

          {/* Scrollable form canvas */}
          <div className="min-h-0 flex-1 overflow-y-auto px-7 py-5 space-y-5">
            {/* Profile Name + Provider Presets */}
            <div className="space-y-3.5">
              <div>
                <label className="field-label" htmlFor="profile-name">
                  方案显示名称（可留空自动生成）
                </label>
                <input
                  id="profile-name"
                  value={name}
                  onChange={(e) => setName(e.target.value)}
                  placeholder={`例如：${activePreset.shortLabel} · ${chatModel || 'qwen4-max'}`}
                  className="control h-[42px] text-[14px]"
                />
              </div>

              <div>
                <span className="field-label">快捷服务商预设（点击自动填入兼容地址）</span>
                <div className="flex flex-wrap gap-2">
                  {PRESETS.map((preset) => {
                    const isSelected = activePreset.id === preset.id;
                    return (
                      <button
                        key={preset.id}
                        type="button"
                        onClick={() => applyPreset(preset)}
                        className={`rounded-full border px-3.5 py-1.5 text-xs font-semibold transition ${
                          isSelected
                            ? 'border-[var(--fg)] bg-[var(--fg)] text-[var(--accent-on)] shadow-2xs'
                            : 'border-[var(--color-border)] bg-[var(--surface)] text-[var(--color-ink-soft)] hover:border-[var(--color-border-strong)] hover:text-[var(--color-ink)]'
                        }`}
                      >
                        {preset.label}
                      </button>
                    );
                  })}
                </div>
                <span className="field-hint">{activePreset.hint}</span>
              </div>
            </div>

            {/* Section 1: Endpoint & Auth */}
            <div className="rounded-[16px] border border-[var(--color-border)] bg-[var(--surface-warm)]/45 p-4.5 space-y-4">
              <div className="flex items-center gap-2 text-xs font-bold tracking-wide text-[var(--color-ink)]">
                <KeyRound size={14} />
                <span>接口地址与 API 密钥</span>
              </div>

              <div>
                <label className="field-label" htmlFor="model-base-url">
                  API Base URL（OpenAI 兼容地址）
                </label>
                <input
                  id="model-base-url"
                  value={baseUrl}
                  onChange={(e) => setBaseUrl(e.target.value)}
                  placeholder="https://dashscope.aliyuncs.com/compatible-mode/v1"
                  className="control h-[42px] font-mono text-[13px]"
                />
              </div>

              <div>
                <div className="mb-1.5 flex items-center justify-between gap-2">
                  <label className="text-xs font-semibold text-[var(--color-ink-soft)]" htmlFor="model-api-key">
                    API Key
                  </label>
                  {editingProfile?.hasApiKey && (
                    <span className="rounded-md border border-[var(--color-border)] bg-[var(--surface)] px-2 py-0.5 font-mono text-[11px] text-[var(--color-ink-mute)]">
                      已存密钥：{editingProfile.maskedApiKey}
                    </span>
                  )}
                </div>
                <div className="relative">
                  <input
                    id="model-api-key"
                    type={showApiKey ? 'text' : 'password'}
                    value={apiKey}
                    onChange={(e) => setApiKey(e.target.value)}
                    placeholder={
                      editingProfile?.hasApiKey
                        ? `留空沿用当前已存密钥（${editingProfile.maskedApiKey}），输入新 Key 则替换`
                        : '输入 sk-... 开头的 API Key'
                    }
                    className="control h-[42px] pr-11 font-mono text-[13px]"
                    autoComplete="off"
                  />
                  <button
                    type="button"
                    onClick={() => setShowApiKey((prev) => !prev)}
                    className="absolute right-2.5 top-1/2 -translate-y-1/2 rounded-md p-1.5 text-[var(--color-ink-mute)] hover:bg-[var(--color-bg-mute)] hover:text-[var(--color-ink)]"
                    aria-label={showApiKey ? '隐藏密钥' : '显示密钥'}
                  >
                    {showApiKey ? <EyeOff size={15} /> : <Eye size={15} />}
                  </button>
                </div>
              </div>
            </div>

            {/* Section 2: Chat Model & Temperature */}
            <div className="rounded-[16px] border border-[var(--color-border)] bg-[var(--surface-warm)]/45 p-4.5 space-y-4">
              <div className="flex items-center gap-2 text-xs font-bold tracking-wide text-[var(--color-ink)]">
                <Cpu size={14} />
                <span>对话模型与生成温度</span>
              </div>

              <div className="grid gap-4 sm:grid-cols-[1fr_190px]">
                <div>
                  <label className="field-label" htmlFor="model-chat-name">
                    对话模型 ID（支持手输任意模型名）
                  </label>
                  <input
                    id="model-chat-name"
                    value={chatModel}
                    onChange={(e) => setChatModel(e.target.value)}
                    placeholder="如 qwen4-max / deepseek-chat / gpt-4o"
                    className="control h-[42px] font-mono text-[13.5px]"
                  />
                </div>

                <div>
                  <div className="mb-1.5 flex items-center justify-between text-xs font-semibold text-[var(--color-ink-soft)]">
                    <label htmlFor="model-temperature">采样温度</label>
                    <span className="rounded bg-[var(--surface)] px-1.5 py-0.5 font-mono text-[11.5px] text-[var(--color-ink)] ring-1 ring-[var(--color-border)]">
                      {temperature.toFixed(1)}
                    </span>
                  </div>
                  <div className="flex h-[42px] items-center rounded-[12px] border border-[var(--color-border)] bg-[var(--surface)] px-3">
                    <input
                      id="model-temperature"
                      type="range"
                      min={0}
                      max={1.5}
                      step={0.1}
                      value={temperature}
                      onChange={(e) => setTemperature(Number.parseFloat(e.target.value))}
                      className="w-full cursor-pointer accent-[var(--fg)]"
                    />
                  </div>
                </div>
              </div>

              <div>
                <span className="text-[11.5px] font-medium text-[var(--color-ink-mute)]">常用模型一键填入：</span>
                <div className="mt-2 flex flex-wrap gap-2">
                  {activePreset.models.map((m) => {
                    const isPicked = chatModel.trim() === m;
                    return (
                      <button
                        key={m}
                        type="button"
                        onClick={() => {
                          setChatModel(m);
                          setTestResult(null);
                        }}
                        className={`rounded-[9px] border px-3 py-1.5 font-mono text-xs transition ${
                          isPicked
                            ? 'border-[var(--fg)] bg-[var(--fg)] font-semibold text-[var(--accent-on)]'
                            : 'border-[var(--color-border)] bg-[var(--surface)] text-[var(--color-ink-soft)] hover:border-[var(--color-border-strong)] hover:text-[var(--color-ink)]'
                        }`}
                      >
                        {m}
                      </button>
                    );
                  })}
                </div>
              </div>
            </div>

            {/* Section 3: Embedding Model Override Card */}
            <div className="rounded-[16px] border border-[var(--color-border)] bg-[var(--surface)] p-4.5">
              <div className="flex items-center justify-between gap-4">
                <div className="min-w-0">
                  <div className="flex items-center gap-2">
                    <Layers size={14} className="shrink-0 text-[var(--color-ink)]" />
                    <span className="text-xs font-bold text-[var(--color-ink)]">独立配置向量模型（Embedding）</span>
                    <span className="rounded-md bg-[var(--color-bg-mute)] px-2 py-0.5 font-mono text-[10.5px] font-semibold text-[var(--color-ink-mute)]">
                      1024 维索引
                    </span>
                  </div>
                  <p className="mt-1 text-[11.5px] leading-relaxed text-[var(--color-ink-mute)]">
                    {customEmbedding
                      ? '已为当前方案开启专属向量接口（如对话走 DeepSeek，向量走百炼 text-embedding-v4）。'
                      : '未开启时仅切换对话大模型；若需上传解析 PDF 文献入库，建议开启并配置 1024 维向量模型。'}
                  </p>
                </div>

                <button
                  type="button"
                  role="switch"
                  aria-checked={customEmbedding}
                  onClick={() => {
                    const next = !customEmbedding;
                    setCustomEmbedding(next);
                    if (next && !embeddingBaseUrl.trim()) {
                      setEmbeddingBaseUrl(baseUrl);
                    }
                  }}
                  className={`relative inline-flex h-6 w-11 shrink-0 items-center rounded-full border transition ${
                    customEmbedding
                      ? 'border-[var(--fg)] bg-[var(--fg)]'
                      : 'border-[var(--color-border-strong)] bg-[var(--color-bg-mute)]'
                  }`}
                >
                  <span
                    className={`inline-block h-4 w-4 rounded-full transition-transform ${
                      customEmbedding
                        ? 'translate-x-5.5 bg-[var(--accent-on)]'
                        : 'translate-x-1 bg-[var(--color-ink-mute)]'
                    }`}
                  />
                </button>
              </div>

              {customEmbedding && (
                <div className="mt-4 space-y-3.5 border-t border-[var(--border-soft)] pt-4">
                  <div>
                    <label className="field-label">Embedding Base URL（留空默认复用上方地址）</label>
                    <input
                      value={embeddingBaseUrl}
                      onChange={(e) => setEmbeddingBaseUrl(e.target.value)}
                      placeholder={baseUrl || 'https://dashscope.aliyuncs.com/compatible-mode/v1'}
                      className="control h-[40px] font-mono text-xs"
                    />
                  </div>
                  <div className="grid gap-3.5 sm:grid-cols-2">
                    <div>
                      <label className="field-label">Embedding API Key（留空复用对话 Key）</label>
                      <input
                        type="password"
                        value={embeddingApiKey}
                        onChange={(e) => setEmbeddingApiKey(e.target.value)}
                        placeholder={editingProfile?.maskedEmbeddingApiKey || '留空复用对话 API Key'}
                        className="control h-[40px] font-mono text-xs"
                      />
                    </div>
                    <div>
                      <label className="field-label">Embedding 模型名称</label>
                      <input
                        value={embeddingModel}
                        onChange={(e) => setEmbeddingModel(e.target.value)}
                        placeholder="text-embedding-v4"
                        className="control h-[40px] font-mono text-xs"
                      />
                    </div>
                  </div>
                  <div className="flex flex-wrap items-center gap-1.5">
                    <span className="text-[11px] text-[var(--color-ink-mute)]">常用向量模型：</span>
                    {activePreset.embeddingModels.map((em) => (
                      <button
                        key={em}
                        type="button"
                        onClick={() => setEmbeddingModel(em)}
                        className={`rounded-md border px-2.5 py-1 font-mono text-[11px] transition ${
                          embeddingModel.trim() === em
                            ? 'border-[var(--fg)] bg-[var(--fg)] font-semibold text-[var(--accent-on)]'
                            : 'border-[var(--color-border)] bg-[var(--surface)] text-[var(--color-ink-soft)] hover:border-[var(--color-border-strong)]'
                        }`}
                      >
                        {em}
                      </button>
                    ))}
                  </div>
                </div>
              )}
            </div>

            {/* Live Connectivity Test Result */}
            {testResult && (
              <div
                className={`rounded-[14px] border p-4 text-xs leading-relaxed space-y-1.5 ${
                  testResult.success
                    ? 'border-[var(--fg)] bg-[var(--color-bg-mute)] text-[var(--color-ink)]'
                    : 'border-red-200 bg-red-50 text-red-700'
                }`}
              >
                <div className="flex items-center justify-between gap-2 font-bold">
                  <span className="flex items-center gap-1.5">
                    {testResult.success ? <Check size={14} /> : <AlertCircle size={14} />}
                    {testResult.message}
                  </span>
                  <span className="rounded-md bg-[var(--surface)]/80 px-2 py-0.5 font-mono text-[11px]">
                    {testResult.latencyMs} ms
                  </span>
                </div>
                {testResult.replyPreview && (
                  <p className="text-[var(--color-ink-mute)]">
                    对话模型 [{testResult.model}] 响应：<span className="font-mono">{testResult.replyPreview}</span>
                  </p>
                )}
                {testResult.embeddingTested && testResult.embeddingMessage && (
                  <div
                    className={`mt-1.5 flex items-center gap-1.5 border-t pt-2 font-semibold ${
                      testResult.embeddingSuccess ? 'border-[var(--color-border)] text-[var(--color-ink)]' : 'border-red-200 text-red-700'
                    }`}
                  >
                    {testResult.embeddingSuccess ? <Check size={13} /> : <AlertCircle size={13} />}
                    <span>{testResult.embeddingMessage}</span>
                  </div>
                )}
              </div>
            )}

            {error && (
              <div className="flex items-start gap-2 rounded-[12px] border border-red-200 bg-red-50 p-3.5 text-xs font-semibold text-red-700">
                <AlertCircle size={15} className="mt-0.5 shrink-0" />
                <span>{error}</span>
              </div>
            )}

            {toast && (
              <div className="flex items-center gap-2 rounded-[12px] border border-[var(--fg)] bg-[var(--color-bg-mute)] p-3.5 text-xs font-bold text-[var(--color-ink)]">
                <Check size={15} />
                <span>{toast}</span>
              </div>
            )}
          </div>

          {/* Sticky Footer Actions */}
          <footer className="flex flex-wrap items-center justify-between gap-3 border-t border-[var(--border-soft)] bg-[var(--surface-warm)]/45 px-7 py-4">
            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={() => void handleTest()}
                disabled={isTesting || isSaving}
                className="secondary-button min-h-[40px] px-4 text-xs font-semibold"
              >
                {isTesting ? <Loader2 size={14} className="animate-spin" /> : <Wifi size={14} />}
                <span className="button-label">测试连接</span>
              </button>

              {editingProfile && (
                <button
                  type="button"
                  onClick={() => void handleDelete(editingProfile.id, editingProfile.name)}
                  disabled={isDeleting || isSaving}
                  className="danger-button min-h-[40px] px-3.5 text-xs"
                  title="删除当前配置方案"
                >
                  {isDeleting ? <Loader2 size={14} className="animate-spin" /> : <Trash2 size={14} />}
                  <span className="button-label">删除</span>
                </button>
              )}
            </div>

            <div className="ml-auto flex items-center gap-2.5">
              {editingProfile ? (
                <>
                  <button
                    type="button"
                    onClick={() => void handleCreateNew(true, editingProfile.id)}
                    disabled={isSaving}
                    className="secondary-button min-h-[40px] px-4 text-xs font-semibold"
                    title="不覆盖当前方案，作为一套全新的配置新增并启用"
                  >
                    <CopyPlus size={14} />
                    <span className="button-label">另存为新方案</span>
                  </button>
                  <button
                    type="button"
                    onClick={() => void handleUpdateExisting()}
                    disabled={isSaving}
                    className="primary-button min-h-[40px] px-5 text-xs"
                  >
                    {isSaving ? <Loader2 size={14} className="animate-spin" /> : <Save size={14} />}
                    <span className="button-label">保存修改</span>
                  </button>
                </>
              ) : (
                <>
                  {profiles.length > 0 && (
                    <button
                      type="button"
                      onClick={() => void handleCreateNew(false, null)}
                      disabled={isSaving}
                      className="secondary-button min-h-[40px] px-4 text-xs font-semibold"
                      title="仅新增到左侧配置列表，不切换当前正在使用的模型"
                    >
                      <span className="button-label">仅保存</span>
                    </button>
                  )}
                  <button
                    type="button"
                    onClick={() => void handleCreateNew(true, null)}
                    disabled={isSaving}
                    className="primary-button min-h-[40px] px-5 text-xs"
                  >
                    {isSaving ? <Loader2 size={14} className="animate-spin" /> : <Plus size={14} />}
                    <span className="button-label">保存并立即启用</span>
                  </button>
                </>
              )}
            </div>
          </footer>
        </section>
      </div>
    </div>
  );
}
