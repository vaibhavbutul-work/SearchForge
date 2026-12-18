import { useEffect, useState } from 'react';
import { nextResultAction } from '../utils/resultNavigation';

function isTyping() {
  const el = document.activeElement;
  return Boolean(el && (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT' || el.isContentEditable));
}

/**
 * j/k (or arrows) move between results, Enter/o opens, e explains, ? opens the shortcut sheet.
 * Results are found through their data-result attribute, so result components stay simple.
 */
export function useResultNavigation(resultCount, { onHelp, resetKey } = {}) {
  const [selected, setSelected] = useState(-1);

  useEffect(() => {
    setSelected(-1);
  }, [resetKey]);

  useEffect(() => {
    const onKeyDown = (e) => {
      if (e.ctrlKey || e.metaKey || e.altKey || isTyping()) return;
      if (document.querySelector('[role="dialog"]')) return;
      const step = nextResultAction(e.key, selected, resultCount);
      if (!step) return;
      e.preventDefault();

      const nodes = document.querySelectorAll('[data-result]');
      const node = nodes[step.index];
      if (step.action === 'help') {
        onHelp?.();
      } else if (step.action === 'open') {
        node?.querySelector('[data-result-link]')?.click();
      } else if (step.action === 'explain') {
        node?.querySelector('[data-result-explain]')?.click();
      } else {
        setSelected(step.index);
        node?.scrollIntoView({ block: 'nearest', behavior: 'smooth' });
        node?.querySelector('[data-result-link]')?.focus({ preventScroll: true });
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [selected, resultCount, onHelp]);

  return selected;
}
