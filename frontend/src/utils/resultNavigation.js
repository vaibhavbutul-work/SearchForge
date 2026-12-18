/**
 * Keyboard navigation over search results (pure logic, so it is testable without a DOM).
 * j / ArrowDown: next result, k / ArrowUp: previous, Enter / o: open, e: toggle "Why this result?",
 * ?: show the shortcut sheet.
 */
export const RESULT_SHORTCUTS = [
  { keys: ['/'], label: 'Focus the search box' },
  { keys: ['j', '↓'], label: 'Next result' },
  { keys: ['k', '↑'], label: 'Previous result' },
  { keys: ['Enter', 'o'], label: 'Open the selected result' },
  { keys: ['e'], label: 'Explain the selected result ("Why this result?")' },
  { keys: ['?'], label: 'Show these shortcuts' },
  { keys: ['Esc'], label: 'Close dialogs / leave the search box' },
];

/**
 * @param {string} key - KeyboardEvent.key
 * @param {number} current - selected index, -1 for none
 * @param {number} count - number of results
 * @returns {{index: number, action: null|'open'|'explain'|'help'}|null} null when the key is not ours
 */
export function nextResultAction(key, current, count) {
  switch (key) {
    case 'j':
    case 'ArrowDown':
      if (count === 0) return null;
      return { index: Math.min(count - 1, current + 1), action: null };
    case 'k':
    case 'ArrowUp':
      if (count === 0) return null;
      return { index: Math.max(0, current - 1), action: null };
    case 'Enter':
    case 'o':
      return current >= 0 ? { index: current, action: 'open' } : null;
    case 'e':
      return current >= 0 ? { index: current, action: 'explain' } : null;
    case '?':
      return { index: current, action: 'help' };
    default:
      return null;
  }
}

/**
 * Merges typeahead sources: history entries that start with the typed text come first, then server
 * suggestions, without duplicates (case-insensitive) and without echoing the exact text typed.
 */
export function mergeSuggestions(typed, history = [], suggestions = [], max = 8) {
  const text = (typed || '').trim().toLowerCase();
  const seen = new Set([text]);
  const out = [];
  const push = (value, source) => {
    const v = (value || '').trim();
    const k = v.toLowerCase();
    if (!v || seen.has(k) || out.length >= max) return;
    seen.add(k);
    out.push({ value: v, source });
  };
  history.filter((h) => !text || h.toLowerCase().startsWith(text)).forEach((h) => push(h, 'history'));
  suggestions.forEach((s) => push(typeof s === 'string' ? s : s?.text ?? s?.term ?? s?.suggestion, 'suggestion'));
  return out;
}
