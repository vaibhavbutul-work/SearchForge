import React, { useState } from 'react';
import RankingExplanation from './RankingExplanation';
import searchService from '../../services/search/searchService';
import styles from './SearchResultItem.module.css';

export default function SearchResultItem({
  result,
  rank = 1,
  mode = 'hybrid',
  query = '',
  fusion = null,
  isSelected = false,
  onExplain,
}) {
  const [isExpanded, setIsExpanded] = useState(false);
  const [copied, setCopied] = useState(false);

  const {
    docId,
    documentId,
    title = 'Untitled Document',
    url = '#',
    snippet = '',
    highlightedSnippet = null,
    score = null,
    domain = '',
    explanation = null,
    matchedTerms = [],
    bm25Score = null,
    semanticScore = null,
    bm25Rank = null,
    semanticRank = null,
    rrfScore = null,
    rerankScore = null,
    firstStageRank = null,
    clickBoost = null,
    fusionContributions = null,
  } = result || {};

  const effectiveId = docId ?? documentId;

  // Extract clean breadcrumb from URL if domain is not provided
  let displayDomain = domain;
  let displayPath = '';
  try {
    const parsedUrl = new URL(url);
    displayDomain = parsedUrl.hostname;
    displayPath = parsedUrl.pathname !== '/' ? parsedUrl.pathname.replace(/\/$/, '') : '';
  } catch {
    displayDomain = domain || url;
  }

  const handleCopyUrl = (e) => {
    e.preventDefault();
    if (url && url !== '#') {
      navigator.clipboard.writeText(url).then(() => {
        setCopied(true);
        setTimeout(() => setCopied(false), 2000);
      }).catch(() => {});
    }
  };

  const handleToggleExplain = () => {
    setIsExpanded((prev) => !prev);
    if (onExplain) {
      onExplain(result);
    }
  };

  return (
    <article
      className={`${styles.resultItem} ${isSelected ? styles.selected : ''}`}
      aria-label={`Result ${rank}: ${title}`}
      data-result=""
    >
      <div className={styles.urlBreadcrumb}>
        <span className={styles.faviconPlaceholder} aria-hidden="true">&#9679;</span>
        <span className={styles.domainText}>{displayDomain}</span>
        {displayPath && <span className={styles.pathText}>&rsaquo; {displayPath}</span>}
        <button
          type="button"
          className={styles.copyBtn}
          onClick={handleCopyUrl}
          title="Copy document URL"
          aria-label={`Copy link for ${title}`}
        >
          {copied ? '✓ Copied' : '⧉ Copy'}
        </button>
      </div>

      <h3 className={styles.title}>
        <a
          href={url}
          target="_blank"
          rel="noopener noreferrer"
          className={styles.titleLink}
          data-result-link=""
          onClick={() => searchService.recordClick(query, effectiveId, rank)}
          onAuxClick={(e) => { if (e.button === 1) searchService.recordClick(query, effectiveId, rank); }}
        >
          {title}
        </a>
      </h3>

      {highlightedSnippet ? (
        <p
          className={styles.snippet}
          dangerouslySetInnerHTML={{ __html: highlightedSnippet }}
        />
      ) : (
        <p className={styles.snippet}>{snippet}</p>
      )}

      <div className={styles.metadataBar}>
        <span className={styles.rankBadge}>#{rank}</span>

        {/* Boost learned from other users' clicks for this query */}
        {clickBoost != null && (
          <span
            className={styles.clickBadge}
            title="People who searched this often opened this result, so it was moved up"
          >
            Clicked: +{Number(clickBoost).toFixed(2)}
          </span>
        )}

        {/* Second-stage cross-encoder reranking: score and movement from the first-stage rank */}
        {rerankScore != null && (
          <span
            className={styles.rerankBadge}
            title={`Cross-encoder relevance logit. First-stage rank #${firstStageRank ?? '-'}`}
          >
            Rerank: {Number(rerankScore).toFixed(2)}
            {firstStageRank != null && firstStageRank !== rank && (
              <span className={firstStageRank > rank ? styles.moveUp : styles.moveDown}>
                {' '}{firstStageRank > rank ? '▲' : '▼'}{Math.abs(firstStageRank - rank)}
              </span>
            )}
          </span>
        )}

        {/* Multi-Modal Hybrid Badges */}
        {rrfScore != null && (
          <span className={styles.rrfBadge} title="Hybrid fusion score combining BM25 and semantic relevance">
            Fused: {typeof rrfScore === 'number' ? rrfScore.toFixed(4) : rrfScore}
          </span>
        )}

        {bm25Score != null && (
          <span className={styles.bm25Badge} title={`BM25 Lexical Score (Rank #${bm25Rank || '-'})`}>
            BM25: {typeof bm25Score === 'number' ? bm25Score.toFixed(2) : bm25Score} {bm25Rank ? `(#${bm25Rank})` : ''}
          </span>
        )}

        {semanticScore != null && (
          <span className={styles.semanticBadge} title={`Dense Vector Cosine Similarity (Rank #${semanticRank || '-'})`}>
            Vector: {typeof semanticScore === 'number' ? `${(semanticScore * 100).toFixed(1)}%` : semanticScore} {semanticRank ? `(#${semanticRank})` : ''}
          </span>
        )}

        {/* Fallback Score Badge for pure lexical/single-mode when sub-scores are not returned */}
        {rrfScore == null && bm25Score == null && semanticScore == null && score != null && (
          <span className={styles.scoreBadge} title="Relevance Score">
            Score: {typeof score === 'number' ? score.toFixed(4) : score}
          </span>
        )}

        <button
          type="button"
          className={styles.explainButton}
          onClick={handleToggleExplain}
          data-result-explain=""
          aria-expanded={isExpanded}
          aria-controls={`explain-panel-${effectiveId}`}
          title="See why this result was ranked here"
        >
          {isExpanded ? 'Hide explanation ▴' : 'Why this result? ▾'}
        </button>
      </div>

      {isExpanded && (
        <RankingExplanation
          explanation={explanation}
          score={score}
          rank={rank}
          docId={effectiveId}
          matchedTerms={matchedTerms}
          bm25Score={bm25Score}
          semanticScore={semanticScore}
          bm25Rank={bm25Rank}
          semanticRank={semanticRank}
          rrfScore={rrfScore}
          fusionContributions={fusionContributions}
          rerankScore={rerankScore}
          firstStageRank={firstStageRank}
          clickBoost={clickBoost}
          fusion={fusion}
          query={query}
        />
      )}
    </article>
  );
}
