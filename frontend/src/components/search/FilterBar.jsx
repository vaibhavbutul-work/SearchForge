import React from 'react';
import styles from './FilterBar.module.css';

/**
 * Faceted filters for search results: domain chips (multi-select) with result counts, and crawl recency.
 * Counts come from the backend over the whole retrieved pool, not just the visible page.
 */
export default function FilterBar({ facets, selectedDomains = [], maxAgeDays = null, onChange }) {
  const domainFacet = facets?.domain || [];
  const ageFacet = facets?.age || [];
  const hasFilters = selectedDomains.length > 0 || maxAgeDays != null;

  if (domainFacet.length === 0 && ageFacet.length === 0 && !hasFilters) {
    return null;
  }

  const toggleDomain = (value) => {
    const next = selectedDomains.includes(value)
      ? selectedDomains.filter((d) => d !== value)
      : [...selectedDomains, value];
    onChange(next, maxAgeDays);
  };

  return (
    <div className={styles.filterBar} role="region" aria-label="Filter results">
      {domainFacet.length > 0 && (
        <div className={styles.group}>
          <span className={styles.groupLabel}>Site</span>
          <div className={styles.chips}>
            {domainFacet.map((facet) => (
              <button
                key={facet.value}
                type="button"
                className={`${styles.chip} ${facet.selected ? styles.chipSelected : ''}`}
                aria-pressed={facet.selected}
                onClick={() => toggleDomain(facet.value)}
                disabled={!facet.selected && facet.count === 0}
              >
                {facet.label}
                <span className={styles.count}>{facet.count}</span>
              </button>
            ))}
          </div>
        </div>
      )}

      {ageFacet.length > 0 && (
        <div className={styles.group}>
          <label htmlFor="age-filter" className={styles.groupLabel}>Crawled</label>
          <select
            id="age-filter"
            className={styles.select}
            value={maxAgeDays != null ? String(maxAgeDays) : ''}
            onChange={(e) => onChange(selectedDomains, e.target.value ? parseInt(e.target.value, 10) : null)}
          >
            {ageFacet.map((facet) => (
              <option key={facet.value || 'any'} value={facet.value}>
                {facet.label} ({facet.count})
              </option>
            ))}
          </select>
        </div>
      )}

      {hasFilters && (
        <button type="button" className={styles.clear} onClick={() => onChange([], null)}>
          Clear filters
        </button>
      )}
    </div>
  );
}
