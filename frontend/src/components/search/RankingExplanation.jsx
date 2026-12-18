import React from 'react';
import styles from './RankingExplanation.module.css';
import { buildReasons, contributionShares, parseFusion } from '../../utils/explainResult';

/**
 * "Why this result?": plain-language reasons first, then the signals behind them
 * (keyword vs. meaning contribution, reranker and click effects, BM25 term breakdown).
 */
export default function RankingExplanation({
  explanation = null,
  score = 0,
  rank = 1,
  docId = null,
  matchedTerms = [],
  bm25Score = null,
  semanticScore = null,
  bm25Rank = null,
  semanticRank = null,
  rrfScore = null,
  fusionContributions = null,
  rerankScore = null,
  firstStageRank = null,
  clickBoost = null,
  fusion = null,
  query = '',
}) {
  const hit = {
    rank, matchedTerms, explanation, bm25Rank, semanticRank, semanticScore,
    fusionContributions, rerankScore, firstStageRank, clickBoost,
  };
  const reasons = buildReasons(hit, { fusion, query });
  const shares = contributionShares(fusionContributions);
  const fusionInfo = parseFusion(fusion);
  const hasBm25Details = explanation && Object.keys(explanation).length > 0;
  const finalScore = rrfScore ?? score;

  return (
    <div
      id={`explain-panel-${docId}`}
      className={styles.explanationPanel}
      role="region"
      aria-label={`Why result ${rank} was ranked here`}
    >
      <div className={styles.panelHeader}>
        <span className={styles.panelTitle}>Why this result?</span>
        <span className={styles.scoreSummary}>
          Rank #{rank}{typeof finalScore === 'number' ? ` · score ${finalScore.toFixed(4)}` : ''}
        </span>
      </div>

      {reasons.length > 0 ? (
        <ul className={styles.reasonList}>
          {reasons.map((reason) => (
            <li key={reason}>{reason}</li>
          ))}
        </ul>
      ) : (
        <p className={styles.reasonEmpty}>No detailed signals were returned for this result.</p>
      )}

      {(bm25Score != null || semanticScore != null) && (
        <div className={styles.signalSection}>
          <div className={styles.subSectionHeader}>
            <span>Signals</span>
            {fusionInfo.method && (
              <span className={styles.fusionTag}>
                {fusionInfo.method === 'convex'
                  ? `Convex fusion · α = ${fusionInfo.alpha}`
                  : `Reciprocal rank fusion · k = ${fusionInfo.k}`}
              </span>
            )}
          </div>

          {shares && (
            <div className={styles.shareBar} aria-label={`Keywords ${Math.round(shares.keyword * 100)}%, meaning ${Math.round(shares.meaning * 100)}%`}>
              <span className={styles.shareKeyword} style={{ width: `${shares.keyword * 100}%` }}>
                {shares.keyword >= 0.12 ? `Keywords ${Math.round(shares.keyword * 100)}%` : ''}
              </span>
              <span className={styles.shareMeaning} style={{ width: `${shares.meaning * 100}%` }}>
                {shares.meaning >= 0.12 ? `Meaning ${Math.round(shares.meaning * 100)}%` : ''}
              </span>
            </div>
          )}

          <dl className={styles.signalGrid}>
            <dt>Keyword search (BM25)</dt>
            <dd>{bm25Rank ? `#${bm25Rank} · score ${Number(bm25Score).toFixed(2)}` : 'not in top results'}</dd>
            <dt>Meaning search (embeddings)</dt>
            <dd>{semanticRank ? `#${semanticRank} · similarity ${(Number(semanticScore) * 100).toFixed(1)}%` : 'not in top results'}</dd>
            {rerankScore != null && (
              <>
                <dt>AI reranker</dt>
                <dd>logit {Number(rerankScore).toFixed(2)}{firstStageRank != null ? ` · was #${firstStageRank}` : ''}</dd>
              </>
            )}
            {clickBoost != null && (
              <>
                <dt>Learned from clicks</dt>
                <dd>+{Number(clickBoost).toFixed(2)} boost</dd>
              </>
            )}
          </dl>
        </div>
      )}

      {hasBm25Details && (
        <details className={styles.termDetails}>
          <summary>Keyword score breakdown (BM25)</summary>
          <div className={styles.tableWrapper}>
            <table className={styles.scoreTable}>
              <thead>
                <tr>
                  <th>Term</th>
                  <th>Times in page</th>
                  <th>Rarity (IDF)</th>
                  <th>Saturation</th>
                  <th>Adds</th>
                </tr>
              </thead>
              <tbody>
                {Object.entries(explanation).map(([termKey, termData]) => {
                  const isPhrase = termKey.startsWith('PHRASE:');
                  const displayTerm = isPhrase ? termKey.replace('PHRASE:', '') : termKey;
                  return (
                    <tr key={termKey}>
                      <td>
                        {isPhrase ? (
                          <span className={styles.phraseCell}>
                            <span className={styles.phraseBadge}>Phrase</span>
                            &ldquo;{displayTerm}&rdquo;
                          </span>
                        ) : (
                          <span className={styles.termCell}>{displayTerm}</span>
                        )}
                      </td>
                      <td>{termData.rawTf}</td>
                      <td>{typeof termData.idf === 'number' ? termData.idf.toFixed(3) : termData.idf}</td>
                      <td>{typeof termData.saturation === 'number' ? termData.saturation.toFixed(3) : termData.saturation}</td>
                      <td className={styles.scoreCell}>
                        +{typeof termData.termScore === 'number' ? termData.termScore.toFixed(3) : termData.termScore}
                      </td>
                    </tr>
                  );
                })}
              </tbody>
            </table>
          </div>
          <p className={styles.formulaNote}>
            BM25 adds up, for each query word, how rare the word is (IDF) times how often it appears in the page,
            with diminishing returns for repeats (saturation) and a correction for page length.
          </p>
        </details>
      )}
    </div>
  );
}
