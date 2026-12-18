/**
 * Turns the ranking signals SearchForge returns for a hit into plain-language reasons for "Why this result?".
 * Pure function: no React, so it can be unit tested.
 */

const pct = (x) => `${Math.round(x * 100)}%`;

/**
 * Parses a fusion description from the API, e.g. "convex(alpha=0.60)" or "rrf(k=60, w_bm25=1.00, w_semantic=1.00)".
 * @returns {{method: 'convex'|'rrf'|null, alpha?: number, k?: number}}
 */
export function parseFusion(fusion) {
  if (!fusion || typeof fusion !== 'string') return { method: null };
  const alpha = fusion.match(/alpha=([0-9.]+)/);
  if (fusion.startsWith('convex')) return { method: 'convex', alpha: alpha ? parseFloat(alpha[1]) : null };
  const k = fusion.match(/k=(\d+)/);
  if (fusion.startsWith('rrf')) return { method: 'rrf', k: k ? parseInt(k[1], 10) : null };
  return { method: null };
}

/**
 * Maps index stems (e.g. "engin") back to the words the user typed ("engines"), so reasons read naturally.
 */
export function displayTerm(term, query) {
  if (!term || !query) return term;
  const stem = String(term).toLowerCase();
  const words = String(query).toLowerCase().match(/[\p{L}\p{N}]+/gu) || [];
  return words.find((w) => w === stem) || words.find((w) => w.startsWith(stem)) || term;
}

/** Share of the fused score contributed by each source, or null when unknown. */
export function contributionShares(fusionContributions) {
  if (!fusionContributions) return null;
  const keyword = Number(fusionContributions.bm25 || 0);
  const meaning = Number(fusionContributions.semantic || 0);
  const total = keyword + meaning;
  if (!(total > 0)) return null;
  return { keyword: keyword / total, meaning: meaning / total };
}

/**
 * @param {Object} hit - normalized search hit (bm25Rank, semanticRank, matchedTerms, explanation, rerankScore, ...)
 * @param {Object} [context] - { fusion, query }
 * @returns {string[]} reasons, most important first
 */
export function buildReasons(hit, context = {}) {
  if (!hit) return [];
  const reasons = [];
  const {
    rank, matchedTerms = [], explanation, bm25Rank, semanticRank, semanticScore,
    fusionContributions, firstStageRank, rerankScore, clickBoost,
  } = hit;

  const realTerms = [...new Set(matchedTerms.filter((t) => t && !String(t).startsWith('PHRASE:'))
    .map((t) => displayTerm(t, context.query)))];
  const phrases = Object.keys(explanation || {}).filter((k) => k.startsWith('PHRASE:')).map((k) => k.slice(7));

  if (phrases.length > 0) {
    reasons.push(`Contains your exact phrase "${phrases[0]}".`);
  }
  if (realTerms.length > 0) {
    reasons.push(`Contains your search ${realTerms.length === 1 ? 'word' : 'words'}: ${realTerms.join(', ')}.`);
  }

  if (explanation && Object.keys(explanation).length > 0) {
    const [topTerm, data] = Object.entries(explanation)
      .filter(([k]) => !k.startsWith('PHRASE:'))
      .sort((a, b) => (b[1]?.termScore || 0) - (a[1]?.termScore || 0))[0] || [];
    if (topTerm && data) {
      const times = data.rawTf === 1 ? 'once' : `${data.rawTf} times`;
      reasons.push(`Strongest keyword match: "${displayTerm(topTerm, context.query)}" appears ${times} and is fairly rare across the index, so it counts a lot.`);
    }
  }

  if (bm25Rank && semanticRank) {
    reasons.push(`Both searches agree: keyword search ranked it #${bm25Rank} and meaning-based search ranked it #${semanticRank}.`);
  } else if (bm25Rank && !semanticRank && semanticScore == null) {
    reasons.push(`Found by keyword search (#${bm25Rank}); the meaning-based model did not rank it near the top.`);
  } else if (semanticRank && !bm25Rank) {
    reasons.push(`Matched on meaning (#${semanticRank} by the embedding model) even though it doesn't use your exact words.`);
  }

  const shares = contributionShares(fusionContributions);
  if (shares) {
    const lead = shares.meaning >= shares.keyword ? 'meaning' : 'keywords';
    reasons.push(`${pct(Math.max(shares.meaning, shares.keyword))} of its hybrid score came from ${lead === 'meaning' ? 'meaning (semantic similarity)' : 'keyword relevance (BM25)'}.`);
  }

  if (rerankScore != null && firstStageRank != null && rank != null) {
    if (firstStageRank > rank) {
      reasons.push(`The AI reranker, which reads your query and the page together, moved it up from #${firstStageRank} to #${rank}.`);
    } else if (firstStageRank < rank) {
      reasons.push(`The AI reranker judged it less relevant than the first search did and moved it down from #${firstStageRank} to #${rank}.`);
    } else {
      reasons.push(`The AI reranker confirmed its position at #${rank}.`);
    }
  }

  if (clickBoost != null && clickBoost > 0) {
    reasons.push('People who searched for this often opened this result, so it was moved up.');
  }

  const fusion = parseFusion(context.fusion);
  if (fusion.method === 'convex' && fusion.alpha != null && bm25Rank && semanticRank) {
    reasons.push(`Hybrid ranking weights meaning ${pct(fusion.alpha)} and keywords ${pct(1 - fusion.alpha)} (tuned on a labelled benchmark).`);
  }

  return reasons;
}
