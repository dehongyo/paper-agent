import type { PaperListItem } from '../../types';
import { BookOpen, ExternalLink, FileText, MessageCircle, Pencil, Trash2 } from 'lucide-react';

interface Props {
  paper: PaperListItem;
  viewMode?: 'list' | 'grid';
  onChat: (paperId: number) => void;
  onEdit: (paperId: number) => void;
  onDelete: (paperId: number) => void;
  onView: (paper: PaperListItem) => void;
}

const statusMap: Record<string, { label: string; className: string }> = {
  UPLOADED: { label: '已上传', className: 'bg-[var(--color-bg-mute)] text-[var(--color-ink-mute)]' },
  PARSING: { label: '解析中', className: 'bg-[var(--color-bg-mute)] text-[var(--color-ink)]' },
  PARSED: { label: '已解析', className: 'bg-[var(--color-bg-mute)] text-[var(--color-ink)]' },
  EMBEDDING: { label: '向量化中', className: 'bg-[var(--color-bg-mute)] text-[var(--color-ink)]' },
  READY: { label: '就绪', className: 'bg-[var(--fg)] text-[var(--accent-on)]' },
  ERROR: { label: '错误', className: 'bg-red-50 text-red-700' },
};

export function PaperCard({ paper, viewMode = 'list', onChat, onEdit, onDelete, onView }: Props) {
  const status = statusMap[paper.status] ?? {
    label: paper.status,
    className: 'bg-[var(--color-bg-mute)] text-[var(--color-ink-mute)]',
  };
  const dateText = paper.publishedAt || new Date(paper.createdAt).toISOString().slice(0, 10);

  if (viewMode === 'list') {
    return (
      <article className="qiewen-paper-card">
        <div className="qiewen-paper-main">
          <div className="flex items-start justify-between gap-3">
            <button
              type="button"
              onClick={() => onView(paper)}
              className="qiewen-paper-title text-left hover:underline decoration-1 underline-offset-4"
            >
              {paper.title}
            </button>
            <span className={`pill shrink-0 ${status.className}`}>{status.label}</span>
          </div>

          <div className="qiewen-paper-meta">
            <span className="font-medium tabular-nums">{dateText}</span>
            <span className="line-clamp-1 max-w-[360px]">{paper.authors || '作者未记录'}</span>
            {paper.tags.slice(0, 4).map((tag) => (
              <span key={tag} className="qiewen-source-badge">
                {tag}
              </span>
            ))}
            {paper.doi && (
              <span className="font-mono text-[11.5px] truncate max-w-[220px]">DOI: {paper.doi}</span>
            )}
          </div>

          <p className="qiewen-paper-summary">
            {paper.summary || '暂无摘要，论文解析与向量化完成后会自动生成结构化中文摘要。'}
          </p>

          <div className="mt-4 flex flex-wrap items-center justify-between gap-3 pt-1">
            <div className="paper-card-actions paper-card-actions-inline">
              <button
                disabled={paper.status !== 'READY'}
                onClick={() => onChat(paper.id)}
                className="paper-card-action-button"
              >
                <MessageCircle size={13} />
                <span className="button-label">问答</span>
              </button>
              <button onClick={() => onView(paper)} className="paper-card-action-button">
                <BookOpen size={13} />
                <span className="button-label">阅读 PDF</span>
              </button>
              <button onClick={() => onEdit(paper.id)} className="paper-card-action-button">
                <Pencil size={13} />
                <span className="button-label">编辑</span>
              </button>
              <button onClick={() => onDelete(paper.id)} className="paper-card-action-button paper-card-danger-action">
                <Trash2 size={13} />
                <span className="button-label">删除</span>
              </button>
            </div>

            {paper.sourceUrl && (
              <a
                href={paper.sourceUrl}
                target="_blank"
                rel="noreferrer"
                className="inline-flex items-center gap-1 text-xs font-semibold text-[var(--color-ink-mute)] hover:text-[var(--color-ink)] hover:underline"
              >
                <ExternalLink size={12} />
                来源链接
              </a>
            )}
          </div>
        </div>

        {/* Clickable mini paper thumbnail preview */}
        <button
          type="button"
          onClick={() => onView(paper)}
          className="qiewen-paper-thumb text-left transition hover:border-[var(--color-border-strong)]"
          title="点击打开 PDF 阅读器"
        >
          <div>
            <div className="qiewen-thumb-header">
              <div className="text-[6.5px] font-mono uppercase tracking-wider text-[var(--color-ink-mute)] truncate">
                #{paper.id} · {status.label}
              </div>
              <div className="qiewen-thumb-title mt-1">{paper.title}</div>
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
                <div className="mt-0.5 h-6 w-full rounded-[3px] border border-[var(--border)] bg-[var(--color-bg-mute)]" />
                <div className="qiewen-thumb-line w-full mt-1" />
                <div className="qiewen-thumb-line w-3/4" />
              </div>
            </div>
          </div>
          <div className="mt-2 flex items-center justify-between border-t border-[var(--border-soft)] pt-1 text-[6.5px] font-mono text-[var(--color-ink-mute)]">
            <span>PDF</span>
            <span>阅读 →</span>
          </div>
        </button>
      </article>
    );
  }

  return (
    <article className="surface paper-card">
      <div className="paper-card-body">
        <div className="flex items-start justify-between gap-3">
          <div className="flex h-9 w-9 shrink-0 items-center justify-center rounded-[var(--radius-sm)] border border-[var(--glass-border-strong)] bg-[var(--color-primary-soft)] text-[var(--color-ink)]">
            <FileText size={16} />
          </div>
          <span className={`pill shrink-0 ${status.className}`}>{status.label}</span>
        </div>

        <h3 className="paper-card-title mt-3.5">
          {paper.title}
        </h3>

        <p className="mt-2 line-clamp-1 text-xs text-[var(--color-ink-mute)]">
          {paper.authors || '作者未记录'}
        </p>
        <p className="mt-0.5 line-clamp-1 text-xs text-[var(--color-ink-mute)]">
          {paper.filename} · {dateText}
        </p>

        {paper.tags.length > 0 && (
          <div className="mt-3 flex flex-wrap gap-1.5">
            {paper.tags.slice(0, 4).map((tag) => (
              <span key={tag} className="pill bg-[var(--surface)] text-[var(--color-ink-soft)] ring-1 ring-[var(--color-border)]">
                {tag}
              </span>
            ))}
          </div>
        )}

        <p className="paper-card-summary">
          {paper.summary || '暂无摘要。'}
        </p>

        {paper.sourceUrl && (
          <a
            href={paper.sourceUrl}
            target="_blank"
            rel="noreferrer"
            className="mt-3 inline-flex items-center gap-1.5 text-xs font-semibold text-[var(--color-ink)] hover:underline"
          >
            <ExternalLink size={12} />
            打开来源
          </a>
        )}
      </div>

      <div className="paper-card-footer">
        <div className="paper-card-actions paper-card-actions-grid4">
          <button
            disabled={paper.status !== 'READY'}
            onClick={() => onChat(paper.id)}
            className="paper-card-action-button"
          >
            <MessageCircle size={13} />
            <span className="button-label">对话</span>
          </button>
          <button onClick={() => onView(paper)} className="paper-card-action-button">
            <BookOpen size={13} />
            <span className="button-label">浏览</span>
          </button>
          <button onClick={() => onEdit(paper.id)} className="paper-card-action-button">
            <Pencil size={13} />
            <span className="button-label">编辑</span>
          </button>
          <button onClick={() => onDelete(paper.id)} className="paper-card-action-button paper-card-danger-action">
            <Trash2 size={13} />
            <span className="button-label">删除</span>
          </button>
        </div>
      </div>
    </article>
  );
}
