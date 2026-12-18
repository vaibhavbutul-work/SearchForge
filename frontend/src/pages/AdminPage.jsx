import React, { useCallback, useEffect, useRef, useState } from 'react';
import Navbar from '../components/layout/Navbar';
import adminService from '../services/admin/adminService';
import styles from './AdminPage.module.css';

const POLL_MS = 2000;

function formatDuration(seconds) {
  if (!seconds) return '0s';
  const m = Math.floor(seconds / 60);
  const s = seconds % 60;
  return m ? `${m}m ${s}s` : `${s}s`;
}

function Stat({ label, value }) {
  return (
    <div className={styles.stat}>
      <span className={styles.statValue}>{value}</span>
      <span className={styles.statLabel}>{label}</span>
    </div>
  );
}

/**
 * Operator console: start/stop crawls with custom seed URLs, watch progress live,
 * browse crawled pages, rebuild the index, and see what users click.
 */
export default function AdminPage() {
  const [keyInput, setKeyInput] = useState('');
  const [hasKey, setHasKey] = useState(Boolean(adminService.getKey()));
  const [status, setStatus] = useState(null);
  const [indexStats, setIndexStats] = useState(null);
  const [feedback, setFeedback] = useState(null);
  const [docs, setDocs] = useState(null);
  const [page, setPage] = useState(0);
  const [seeds, setSeeds] = useState('');
  const [message, setMessage] = useState(null);
  const [busy, setBusy] = useState(false);
  const pollRef = useRef(null);

  const showError = (err) => {
    if (err?.status === 401) {
      setMessage({ type: 'error', text: 'The admin API key was rejected. Check SEARCHFORGE_ADMIN_API_KEY on the server.' });
      adminService.setKey('');
      setHasKey(false);
    } else {
      setMessage({ type: 'error', text: err?.message || 'Request failed' });
    }
  };

  const loadPublic = useCallback(async () => {
    try {
      const [stats, clicks] = await Promise.all([adminService.getIndexStats(), adminService.getFeedbackStats()]);
      setIndexStats(stats);
      setFeedback(clicks);
    } catch {
      // Public panels are best-effort
    }
  }, []);

  const loadStatus = useCallback(async () => {
    try {
      setStatus(await adminService.getCrawlStatus());
    } catch (err) {
      showError(err);
    }
  }, []);

  const loadDocs = useCallback(async (pageIndex) => {
    try {
      setDocs(await adminService.listDocuments(pageIndex, 10));
    } catch (err) {
      showError(err);
    }
  }, []);

  useEffect(() => {
    loadPublic();
  }, [loadPublic]);

  useEffect(() => {
    if (hasKey) {
      loadStatus();
      loadDocs(page);
    }
  }, [hasKey, page, loadStatus, loadDocs]);

  // Poll while a crawl is running, then refresh documents and stats when it ends
  useEffect(() => {
    const running = status?.isRunning || status?.state === 'STOPPING';
    if (!hasKey || !running) {
      return undefined;
    }
    pollRef.current = setInterval(async () => {
      try {
        const next = await adminService.getCrawlStatus();
        setStatus(next);
        if (!next.isRunning && next.state !== 'STOPPING') {
          loadDocs(0);
          setPage(0);
          loadPublic();
        }
      } catch (err) {
        showError(err);
      }
    }, POLL_MS);
    return () => clearInterval(pollRef.current);
  }, [hasKey, status?.isRunning, status?.state, loadDocs, loadPublic]);

  const saveKey = (e) => {
    e.preventDefault();
    if (!keyInput.trim()) return;
    adminService.setKey(keyInput.trim());
    setKeyInput('');
    setMessage(null);
    setHasKey(true);
  };

  const forgetKey = () => {
    adminService.setKey('');
    setHasKey(false);
    setStatus(null);
    setDocs(null);
  };

  const run = async (action, successText) => {
    setBusy(true);
    setMessage(null);
    try {
      const result = await action();
      if (successText) setMessage({ type: 'success', text: successText(result) });
      await loadStatus();
    } catch (err) {
      showError(err);
    } finally {
      setBusy(false);
    }
  };

  const seedList = seeds.split(/\s+/).filter(Boolean);
  const running = status?.isRunning || status?.state === 'STOPPING';

  return (
    <>
      <Navbar />
      <main className={styles.page}>
        <header className={styles.header}>
          <h1>Admin console</h1>
          <p>Crawl new pages, watch progress, and keep the index healthy.</p>
        </header>

        {message && (
          <div className={message.type === 'error' ? styles.error : styles.success} role="status">
            {message.text}
          </div>
        )}

        <section className={styles.card} aria-labelledby="key-heading">
          <h2 id="key-heading">Admin access</h2>
          {hasKey ? (
            <div className={styles.row}>
              <span className={styles.muted}>API key saved for this browser tab only.</span>
              <button type="button" className={styles.secondary} onClick={forgetKey}>Forget key</button>
            </div>
          ) : (
            <form className={styles.row} onSubmit={saveKey}>
              <label htmlFor="admin-key" className={styles.srOnly}>Admin API key</label>
              <input
                id="admin-key"
                type="password"
                autoComplete="off"
                className={styles.input}
                placeholder="Admin API key (X-API-KEY)"
                value={keyInput}
                onChange={(e) => setKeyInput(e.target.value)}
              />
              <button type="submit" className={styles.primary}>Unlock</button>
              <span className={styles.muted}>Stored in sessionStorage only; cleared when you close the tab.</span>
            </form>
          )}
        </section>

        <div className={styles.grid}>
          <section className={styles.card} aria-labelledby="crawl-heading">
            <h2 id="crawl-heading">
              Crawler
              {status && <span className={`${styles.badge} ${styles[`state${status.state}`] || ''}`}>{status.state}</span>}
            </h2>
            {status ? (
              <div className={styles.stats}>
                <Stat label="Pages crawled" value={status.pagesCrawled} />
                <Stat label="Failed" value={status.pagesFailed} />
                <Stat label="In queue" value={status.frontierQueueSize} />
                <Stat label="Elapsed" value={formatDuration(status.elapsedSeconds)} />
              </div>
            ) : (
              <p className={styles.muted}>{hasKey ? 'Loading…' : 'Unlock with the admin key to control the crawler.'}</p>
            )}
            <label htmlFor="seeds" className={styles.fieldLabel}>Seed URLs (one per line; leave empty for the configured defaults)</label>
            <textarea
              id="seeds"
              className={styles.textarea}
              rows={4}
              placeholder={'https://en.wikipedia.org/wiki/Information_retrieval\nhttps://docs.spring.io/spring-boot/'}
              value={seeds}
              onChange={(e) => setSeeds(e.target.value)}
              disabled={!hasKey}
            />
            <div className={styles.row}>
              <button
                type="button"
                className={styles.primary}
                disabled={!hasKey || busy || running}
                onClick={() => run(() => adminService.startCrawl(seedList),
                  () => `Crawl started${seedList.length ? ` from ${seedList.length} seed URL${seedList.length > 1 ? 's' : ''}` : ''}.`)}
              >
                Start crawl
              </button>
              <button type="button" className={styles.secondary} disabled={!hasKey || busy || !running}
                onClick={() => run(() => adminService.stopCrawl(), () => 'Stop requested; the crawler finishes its current pages.')}>
                Stop
              </button>
              <button type="button" className={styles.secondary} disabled={!hasKey || busy || running}
                onClick={() => run(() => adminService.resetCrawl(), () => 'Crawler state reset.')}>
                Reset
              </button>
            </div>
            <p className={styles.hint}>
              The crawler respects robots.txt, stays polite with per-host delays, and refuses private or internal
              addresses (SSRF protection).
            </p>
          </section>

          <section className={styles.card} aria-labelledby="index-heading">
            <h2 id="index-heading">Index</h2>
            {indexStats ? (
              <div className={styles.stats}>
                <Stat label="Documents" value={indexStats.totalIndexedDocuments} />
                <Stat label="Unique terms" value={indexStats.vocabularySize ?? indexStats.totalTerms} />
                <Stat label="Postings" value={indexStats.totalPostings} />
                <Stat label="Avg. length" value={Number(indexStats.averageDocumentLength || 0).toFixed(1)} />
              </div>
            ) : <p className={styles.muted}>Loading…</p>}
            <button
              type="button"
              className={styles.secondary}
              disabled={!hasKey || busy || running}
              onClick={() => {
                if (window.confirm('Rebuild the whole inverted index from stored pages? Search stays available but may be slower meanwhile.')) {
                  run(() => adminService.rebuildIndex(), () => 'Index rebuilt.').then(loadPublic);
                }
              }}
            >
              Rebuild index
            </button>

            <h3 className={styles.subheading}>What people click</h3>
            {feedback && feedback.totalClicks > 0 ? (
              <>
                <p className={styles.muted}>{feedback.totalClicks} clicks across {feedback.queriesWithClicks} queries</p>
                <ol className={styles.topQueries}>
                  {Object.entries(feedback.topQueries || {}).map(([q, n]) => (
                    <li key={q}><span>{q}</span><span className={styles.muted}>{n}</span></li>
                  ))}
                </ol>
              </>
            ) : (
              <p className={styles.muted}>No clicks recorded yet. Clicks on search results appear here.</p>
            )}
          </section>
        </div>

        {hasKey && docs && (
          <section className={styles.card} aria-labelledby="docs-heading">
            <h2 id="docs-heading">Crawled pages <span className={styles.muted}>({docs.totalElements})</span></h2>
            <div className={styles.tableWrap}>
              <table className={styles.table}>
                <thead>
                  <tr><th>Title</th><th>Site</th><th>Status</th><th>Crawled</th></tr>
                </thead>
                <tbody>
                  {(docs.content || []).map((doc) => (
                    <tr key={doc.id}>
                      <td><a href={doc.url} target="_blank" rel="noopener noreferrer">{doc.title || doc.url}</a></td>
                      <td>{doc.domain}</td>
                      <td>{doc.httpStatusCode}</td>
                      <td>{doc.crawledAt ? new Date(doc.crawledAt).toLocaleString() : '—'}</td>
                    </tr>
                  ))}
                </tbody>
              </table>
            </div>
            <div className={styles.row}>
              <button type="button" className={styles.secondary} disabled={docs.first} onClick={() => setPage((p) => Math.max(0, p - 1))}>
                ← Newer
              </button>
              <span className={styles.muted}>Page {docs.number + 1} of {Math.max(1, docs.totalPages)}</span>
              <button type="button" className={styles.secondary} disabled={docs.last} onClick={() => setPage((p) => p + 1)}>
                Older →
              </button>
            </div>
          </section>
        )}
      </main>
    </>
  );
}
