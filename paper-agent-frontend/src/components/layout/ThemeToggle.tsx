import { Moon, Sun } from 'lucide-react';
import { useCallback, useEffect, useState } from 'react';

const STORAGE_KEY = 'paper-agent-theme';

function getInitialTheme(): 'light' | 'dark' {
  return (localStorage.getItem(STORAGE_KEY) as 'light' | 'dark') || 'light';
}

interface Props {
  showLabel?: boolean;
}

export function ThemeToggle({ showLabel = false }: Props) {
  const [theme, setTheme] = useState<'light' | 'dark'>(getInitialTheme);

  useEffect(() => {
    document.documentElement.setAttribute('data-theme', theme);
  }, [theme]);

  const toggle = useCallback(() => {
    setTheme((prev) => {
      const next = prev === 'light' ? 'dark' : 'light';
      document.documentElement.setAttribute('data-theme', next);
      localStorage.setItem(STORAGE_KEY, next);
      return next;
    });
  }, []);

  const isDark = theme === 'dark';

  if (showLabel) {
    return (
      <button
        type="button"
        onClick={toggle}
        className="sidebar-nav-button text-xs font-medium"
        aria-label={isDark ? '切换到亮色模式' : '切换到暗色模式'}
        title={isDark ? '切换到亮色模式' : '切换到暗色模式'}
      >
        {isDark ? <Sun size={16} className="sidebar-nav-icon" /> : <Moon size={16} className="sidebar-nav-icon" />}
        <span className="sidebar-nav-copy">
          <span className="block truncate">{isDark ? '亮色模式' : '暗色模式'}</span>
        </span>
      </button>
    );
  }

  return (
    <button
      type="button"
      onClick={toggle}
      className="icon-button h-9 w-9"
      aria-label={isDark ? '切换到亮色模式' : '切换到暗色模式'}
      title={isDark ? '切换到亮色模式' : '切换到暗色模式'}
    >
      {isDark ? <Sun size={16} /> : <Moon size={16} />}
    </button>
  );
}
