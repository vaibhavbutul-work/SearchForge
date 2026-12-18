/**
 * Light/dark theme. The choice is stored in localStorage; with no stored choice the OS setting wins.
 * index.html applies the theme before React renders, so there is no flash of the wrong colors.
 */
export const THEME_KEY = 'searchforge.theme';

export function resolveTheme(stored, prefersDark) {
  if (stored === 'light' || stored === 'dark') return stored;
  return prefersDark ? 'dark' : 'light';
}

function safeStorage() {
  try {
    return typeof localStorage !== 'undefined' ? localStorage : null;
  } catch {
    return null;
  }
}

export function currentTheme() {
  if (typeof document !== 'undefined' && document.documentElement.dataset.theme) {
    return document.documentElement.dataset.theme;
  }
  const prefersDark = typeof window !== 'undefined' && window.matchMedia?.('(prefers-color-scheme: dark)').matches;
  return resolveTheme(safeStorage()?.getItem(THEME_KEY), prefersDark);
}

export function applyTheme(theme) {
  if (typeof document !== 'undefined') {
    document.documentElement.dataset.theme = theme;
    document.documentElement.style.colorScheme = theme;
  }
  safeStorage()?.setItem(THEME_KEY, theme);
}
