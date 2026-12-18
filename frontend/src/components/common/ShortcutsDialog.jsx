import React, { useEffect, useRef } from 'react';
import { RESULT_SHORTCUTS } from '../../utils/resultNavigation';
import styles from './ShortcutsDialog.module.css';

export default function ShortcutsDialog({ isOpen, onClose }) {
  const closeRef = useRef(null);

  useEffect(() => {
    if (!isOpen) return undefined;
    closeRef.current?.focus();
    const onKey = (e) => {
      if (e.key === 'Escape' || e.key === '?') {
        e.preventDefault();
        onClose();
      }
    };
    window.addEventListener('keydown', onKey);
    return () => window.removeEventListener('keydown', onKey);
  }, [isOpen, onClose]);

  if (!isOpen) return null;

  return (
    <div className={styles.backdrop} onMouseDown={onClose}>
      <div
        className={styles.dialog}
        role="dialog"
        aria-modal="true"
        aria-labelledby="shortcuts-title"
        onMouseDown={(e) => e.stopPropagation()}
      >
        <div className={styles.header}>
          <h2 id="shortcuts-title">Keyboard shortcuts</h2>
          <button ref={closeRef} type="button" className={styles.close} onClick={onClose} aria-label="Close">
            &times;
          </button>
        </div>
        <dl className={styles.list}>
          {RESULT_SHORTCUTS.map((s) => (
            <React.Fragment key={s.label}>
              <dt>
                {s.keys.map((k, i) => (
                  <React.Fragment key={k}>
                    {i > 0 && <span className={styles.or}>or</span>}
                    <kbd>{k}</kbd>
                  </React.Fragment>
                ))}
              </dt>
              <dd>{s.label}</dd>
            </React.Fragment>
          ))}
        </dl>
      </div>
    </div>
  );
}
