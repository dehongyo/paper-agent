import { useEffect, useRef, useState } from 'react';
import type { KeyboardEvent, ReactNode } from 'react';
import { ArrowUp, Loader2, Send } from 'lucide-react';

interface Props {
  onSend: (message: string) => void;
  isLoading: boolean;
  variant?: 'footer' | 'hero';
  toolbarLeft?: ReactNode;
}

export function ChatInput({ onSend, isLoading, variant = 'footer', toolbarLeft }: Props) {
  const [input, setInput] = useState('');
  const textareaRef = useRef<HTMLTextAreaElement>(null);

  useEffect(() => {
    const el = textareaRef.current;
    if (el) {
      el.style.height = 'auto';
      const maxH = variant === 'hero' ? 200 : 160;
      el.style.height = `${Math.min(el.scrollHeight, maxH)}px`;
    }
  }, [input, variant]);

  const handleSend = () => {
    const trimmed = input.trim();
    if (!trimmed || isLoading) return;
    onSend(trimmed);
    setInput('');
  };

  const handleKeyDown = (event: KeyboardEvent<HTMLTextAreaElement>) => {
    if (event.key === 'Enter' && !event.shiftKey) {
      event.preventDefault();
      handleSend();
    }
  };

  if (variant === 'hero') {
    return (
      <div className="qiewen-hero-composer">
        <textarea
          ref={textareaRef}
          value={input}
          onChange={(event) => setInput(event.target.value)}
          onKeyDown={handleKeyDown}
          placeholder={isLoading ? 'AI 正在检索证据并生成回答...' : '输入任何你想探究的科研问题、论文方法拆解或跨文献综述任务…'}
          disabled={isLoading}
          rows={4}
          className="min-h-[96px] w-full resize-none border-0 bg-transparent px-1 py-1 text-[15.5px] leading-relaxed text-[var(--color-ink)] placeholder:text-[var(--color-ink-mute)] focus:outline-none disabled:opacity-50"
        />
        <div className="mt-3 flex flex-wrap items-center justify-between gap-3 pt-2">
          <div className="flex flex-wrap items-center gap-2">
            {toolbarLeft}
          </div>
          <div className="ml-auto flex items-center gap-3">
            <button
              type="button"
              onClick={handleSend}
              disabled={!input.trim() || isLoading}
              className="primary-icon-button h-10 w-10 rounded-full"
              aria-label="发送消息"
            >
              {isLoading ? <Loader2 size={17} className="animate-spin" /> : <ArrowUp size={18} />}
            </button>
          </div>
        </div>
      </div>
    );
  }

  return (
    <div className="chat-composer">
      <div className="mx-auto max-w-[1120px]">
        <div className="rounded-[16px] border border-[var(--color-border)] bg-[var(--surface)] px-3.5 py-2.5 shadow-[var(--shadow-sm)] transition focus-within:border-[var(--fg)]">
          <textarea
            ref={textareaRef}
            value={input}
            onChange={(event) => setInput(event.target.value)}
            onKeyDown={handleKeyDown}
            placeholder={isLoading ? 'AI 正在回复...' : '继续追问，Enter 发送，Shift+Enter 换行'}
            disabled={isLoading}
            rows={1}
            className="min-h-[38px] w-full resize-none border-0 bg-transparent px-1 py-1 text-sm leading-relaxed text-[var(--color-ink)] placeholder:text-[var(--color-ink-mute)] focus:outline-none disabled:opacity-50"
          />
          <div className="mt-1.5 flex flex-wrap items-center justify-between gap-2 pt-1">
            <div className="flex flex-wrap items-center gap-2">
              {toolbarLeft}
            </div>
            <div className="ml-auto flex items-center gap-2.5">
              <span className="hidden sm:inline text-[11px] text-[var(--color-ink-mute)]">
                Enter 发送 · Shift+Enter 换行
              </span>
              <button
                type="button"
                onClick={handleSend}
                disabled={!input.trim() || isLoading}
                className="primary-icon-button h-9 w-9 rounded-full"
                aria-label="发送消息"
              >
                {isLoading ? <Loader2 size={16} className="animate-spin" /> : <Send size={15} />}
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
