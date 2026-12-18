import React, { useState, useEffect, useCallback, useMemo } from 'react';
import { useSearchParams, useNavigate } from 'react-router-dom';
import SearchHeader from '../components/search/SearchHeader';
import SearchStats from '../components/search/SearchStats';
import SearchModeSelector, { SEARCH_MODES } from '../components/search/SearchModeSelector';
import TopKSelector from '../components/search/TopKSelector';
import SearchResultsList from '../components/search/SearchResultsList';
import SearchLoadingState from '../components/search/SearchLoadingState';
import SearchEmptyState from '../components/search/SearchEmptyState';
import SearchErrorState from '../components/search/SearchErrorState';
import AnswerPanel from '../components/search/AnswerPanel';
import FilterBar from '../components/search/FilterBar';
import searchService from '../services/search/searchService';
import { useSearchHistory } from '../hooks/useSearchHistory';
import { useResultNavigation } from '../hooks/useResultNavigation';
import ShortcutsDialog from '../components/common/ShortcutsDialog';
import styles from './SearchPage.module.css';

export default function SearchPage() {
  const [searchParams] = useSearchParams();
  const navigate = useNavigate();
  const { addSearch } = useSearchHistory();

  // URL search parameters (Persistence & Shareability)
  const query = searchParams.get('q') || '';
  const rawMode = searchParams.get('mode') || 'hybrid';
  // Normalize legacy 'ranked' alias to 'lexical'
  const mode = rawMode === 'ranked' ? 'lexical' : rawMode;
  const filter = searchParams.get('filter') || '';
  const parsedLimit = parseInt(searchParams.get('limit') || '10', 10);
  const limit = Number.isInteger(parsedLimit) && parsedLimit >= 1 && parsedLimit <= 100 ? parsedLimit : 10;
  // Second-stage cross-encoder reranking (?rerank=1), kept in the URL so shared links reproduce the ranking
  const rerank = searchParams.get('rerank') === '1';
  // Facet filters (?domain=a.com&domain=b.org&age=30)
  const domainKey = searchParams.getAll('domain').join(',');
  const selectedDomains = useMemo(() => (domainKey ? domainKey.split(',') : []), [domainKey]);
  const parsedAge = parseInt(searchParams.get('age') || '', 10);
  const maxAgeDays = Number.isInteger(parsedAge) && parsedAge > 0 ? parsedAge : null;

  // Backend response state
  const [searchData, setSearchData] = useState({
    totalHits: 0,
    executionTimeMs: 0,
    mode: 'hybrid',
    fallback: false,
    fallbackReason: null,
    didYouMean: null,
    results: [],
  });
  const [isLoading, setIsLoading] = useState(false);
  const [shortcutsOpen, setShortcutsOpen] = useState(false);
  const [linkCopied, setLinkCopied] = useState(false);
  const [error, setError] = useState(null);

  // Updates URL parameters preserving shareable state across refreshes
  const updateUrlParams = useCallback((newQuery, newMode, newFilter, newLimit, newRerank) => {
    const params = new URLSearchParams();
    if (newQuery && newQuery.trim()) {
      params.set('q', newQuery.trim());
    }
    if (newMode && newMode !== 'hybrid') {
      params.set('mode', newMode);
    }
    if (newMode === 'filtered' && newFilter && newFilter.trim()) {
      params.set('filter', newFilter.trim());
    }
    const resolvedLimit = newLimit !== undefined ? newLimit : limit;
    if (resolvedLimit && resolvedLimit !== 10) {
      params.set('limit', resolvedLimit.toString());
    }
    const resolvedRerank = newRerank !== undefined ? newRerank : rerank;
    if (resolvedRerank && newMode !== 'filtered') {
      params.set('rerank', '1');
    }
    if (newMode !== 'filtered') {
      selectedDomains.forEach((d) => params.append('domain', d));
      if (maxAgeDays) {
        params.set('age', String(maxAgeDays));
      }
    }

    const queryString = params.toString();
    navigate(queryString ? `/search?${queryString}` : '/search');
  }, [navigate, limit, rerank, selectedDomains, maxAgeDays]);

  // Execute search via searchService
  const executeSearch = useCallback(async (searchQuery, searchMode, searchFilter, searchLimit, searchRerank = false, searchDomains = [], searchAge = null) => {
    if (!searchQuery || !searchQuery.trim()) {
      setSearchData({
        totalHits: 0,
        executionTimeMs: 0,
        mode: searchMode,
        fallback: false,
        fallbackReason: null,
        didYouMean: null,
        results: [],
      });
      setIsLoading(false);
      setError(null);
      return;
    }

    if (searchMode === 'filtered' && (!searchFilter || !searchFilter.trim())) {
      setError("Filtered mode requires a Boolean filter expression (e.g. 'java OR postgres'). Please provide a filter above.");
      setIsLoading(false);
      return;
    }

    setIsLoading(true);
    setError(null);

    // Save to local search history
    addSearch(searchQuery.trim());

    try {
      const response = await searchService.search(searchQuery.trim(), {
        mode: searchMode,
        filter: searchFilter ? searchFilter.trim() : '',
        limit: searchLimit,
        explain: true,
        rerank: searchRerank,
        domains: searchDomains,
        maxAgeDays: searchAge,
        facets: true,
      });

      setSearchData({
        totalHits: response.totalHits,
        executionTimeMs: response.executionTimeMs,
        mode: response.mode,
        fallback: response.fallback,
        fallbackReason: response.fallbackReason,
        didYouMean: response.didYouMean,
        reranker: response.reranker,
        facets: response.facets,
        fusion: response.fusion,
        results: response.results,
      });
    } catch (err) {
      setError(err.message || 'Unable to connect to SearchForge backend server.');
    } finally {
      setIsLoading(false);
    }
  }, [addSearch]);

  useEffect(() => {
    executeSearch(query, mode, filter, limit, rerank, selectedDomains, maxAgeDays);
  }, [query, mode, filter, limit, rerank, selectedDomains, maxAgeDays, executeSearch]);

  // Applies facet filters while keeping every other URL parameter
  const handleFiltersChange = useCallback((newDomains, newAge) => {
    const params = new URLSearchParams(searchParams);
    params.delete('domain');
    params.delete('age');
    newDomains.forEach((d) => params.append('domain', d));
    if (newAge) {
      params.set('age', String(newAge));
    }
    navigate(`/search?${params.toString()}`);
  }, [searchParams, navigate]);

  const handleQuerySubmit = (newQuery) => {
    updateUrlParams(newQuery, mode, filter, limit);
  };

  const handleModeChange = (newMode) => {
    updateUrlParams(query, newMode, filter, limit);
  };

  const handleFilterChange = (newFilter) => {
    updateUrlParams(query, mode, newFilter, limit);
  };

  const handleLimitChange = (newLimit) => {
    updateUrlParams(query, mode, filter, newLimit);
  };

  const openShortcuts = useCallback(() => setShortcutsOpen(true), []);
  const closeShortcuts = useCallback(() => setShortcutsOpen(false), []);
  const selectedIndex = useResultNavigation(searchData.results.length, {
    onHelp: openShortcuts,
    resetKey: searchParams.toString(),
  });

  // Every search setting lives in the URL, so the current address is a shareable link
  const handleCopyLink = async () => {
    try {
      await navigator.clipboard.writeText(window.location.href);
      setLinkCopied(true);
      setTimeout(() => setLinkCopied(false), 1800);
    } catch {
      window.prompt('Copy this link:', window.location.href);
    }
  };

  const handleDidYouMeanClick = (suggestedQuery) => {
    updateUrlParams(suggestedQuery, mode, filter, limit);
  };

  const activeModeObj = SEARCH_MODES.find((m) => m.id === mode) || SEARCH_MODES[0];
  const modeLabel = activeModeObj.label;

  return (
    <div className={styles.pageContainer}>
      <SearchHeader query={query} onSearch={handleQuerySubmit} />

      <main className={styles.contentWrapper}>
        {/* Controls Bar: Stats, Mode Selector & Top-K Limit */}
        <div style={{ display: 'flex', flexWrap: 'wrap', alignItems: 'center', justifyContent: 'space-between', gap: 'var(--space-3)', marginBottom: 'var(--space-4)' }}>
          {query.trim() !== '' && !isLoading && !error && (
            <SearchStats
              totalHits={searchData.totalHits}
              executionTimeMs={searchData.executionTimeMs}
              searchMode={modeLabel}
              didYouMean={searchData.didYouMean}
              onDidYouMeanClick={handleDidYouMeanClick}
            />
          )}
          {query.trim() !== '' && !isLoading && !error && (
            <div className={styles.shareTools}>
              <button type="button" className={styles.toolButton} onClick={handleCopyLink} title="Copy a link to these exact results">
                {linkCopied ? 'Link copied ✓' : 'Copy link'}
              </button>
              <button type="button" className={styles.toolButton} onClick={openShortcuts} title="Keyboard shortcuts (?)">
                ⌨ Shortcuts
              </button>
            </div>
          )}

          <div style={{ marginLeft: 'auto', display: 'flex', alignItems: 'center', gap: 'var(--space-3)', flexWrap: 'wrap' }}>
            <SearchModeSelector
              currentMode={mode}
              currentFilter={filter}
              onModeChange={handleModeChange}
              onFilterChange={handleFilterChange}
            />
            <TopKSelector
              limit={limit}
              onLimitChange={handleLimitChange}
            />
            {mode !== 'filtered' && (
              <label
                className={styles.rerankToggle}
                title="Rescore the top 20 results with a cross-encoder model that reads the query and each page together"
              >
                <input
                  type="checkbox"
                  checked={rerank}
                  onChange={(e) => updateUrlParams(query, mode, filter, limit, e.target.checked)}
                />
                Rerank
              </label>
            )}
          </div>
        </div>

        {rerank && searchData.reranker && searchData.reranker.startsWith('not applied') && (
          <p className={styles.rerankNote} role="status">
            Reranking was skipped ({searchData.reranker.replace('not applied: ', '')}). Showing first-stage ranking.
          </p>
        )}

        {/* Fallback Graceful Degradation Banner */}
        {searchData.fallback && (
          <div className={styles.fallbackBanner} role="alert">
            <span className={styles.fallbackIcon}>⚠️</span>
            <div className={styles.fallbackContent}>
              <strong>Notice: Automatic Fallback to Lexical Search</strong>
              <p>
                {searchData.fallbackReason || 'Dense semantic retrieval was temporarily unavailable; results were gracefully retrieved using lexical BM25 search.'}
              </p>
            </div>
          </div>
        )}

        {/* Loading Skeleton */}
        {isLoading && (
          <div className={styles.resultsArea}>
            <SearchLoadingState count={4} />
          </div>
        )}

        {/* Error State */}
        {!isLoading && error && (
          <div className={styles.resultsArea}>
            <SearchErrorState
              message={error}
              onRetry={() => executeSearch(query, mode, filter, limit, rerank, selectedDomains, maxAgeDays)}
            />
          </div>
        )}

        {/* Search Results */}
        {!isLoading && !error && query.trim() !== '' && (
          <div className={styles.resultsArea}>
            {mode !== 'filtered' && (
              <FilterBar
                facets={searchData.facets}
                selectedDomains={selectedDomains}
                maxAgeDays={maxAgeDays}
                onChange={handleFiltersChange}
              />
            )}
            {searchData.results.length === 0 ? (
              <SearchEmptyState query={query} />
            ) : (
              <>
              <AnswerPanel query={query} mode={mode} domains={selectedDomains} maxAgeDays={maxAgeDays} />
              <SearchResultsList
                results={searchData.results}
                mode={mode}
                query={query}
                fusion={searchData.fusion}
                selectedIndex={selectedIndex}
              />
              </>
            )}
          </div>
        )}

        {/* Initial Prompt when visiting /search without query */}
        {!isLoading && !error && query.trim() === '' && (
          <div style={{ textAlign: 'center', padding: '4rem 0', color: 'var(--color-text-secondary)' }}>
            <p style={{ fontSize: 'var(--text-base)', marginBottom: 'var(--space-2)' }}>
              Please enter a search query in the header above or press <kbd style={{ padding: '2px 5px', border: '1px solid var(--color-border)', borderRadius: '3px', background: 'var(--color-surface)', fontFamily: 'var(--font-mono)' }}>/</kbd> to focus.
            </p>
            <p style={{ fontSize: 'var(--text-xs)', color: 'var(--color-text-muted)' }}>
              Active Mode: <strong>{modeLabel}</strong> &bull; Or return to the <a href="/">homepage</a>.
            </p>
          </div>
        )}
      </main>
      <ShortcutsDialog isOpen={shortcutsOpen} onClose={closeShortcuts} />
    </div>
  );
}
