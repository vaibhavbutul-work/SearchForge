import test from 'node:test';
import assert from 'node:assert/strict';
import { buildReasons, contributionShares, parseFusion } from '../src/utils/explainResult.js';

test('explainResult - parses fusion descriptions', () => {
  assert.deepEqual(parseFusion('convex(alpha=0.60)'), { method: 'convex', alpha: 0.6 });
  assert.deepEqual(parseFusion('rrf(k=60, w_bm25=1.00, w_semantic=1.00)'), { method: 'rrf', k: 60 });
  assert.deepEqual(parseFusion(null), { method: null });
});

test('explainResult - contribution shares', () => {
  const s = contributionShares({ bm25: 0.1, semantic: 0.3 });
  assert.ok(Math.abs(s.keyword - 0.25) < 1e-9);
  assert.ok(Math.abs(s.meaning - 0.75) < 1e-9);
  assert.equal(contributionShares({}), null);
  assert.equal(contributionShares(null), null);
});

test('explainResult - hybrid hit with rerank and clicks gets every reason', () => {
  const reasons = buildReasons({
    rank: 2,
    matchedTerms: ['bm25', 'rank'],
    explanation: {
      bm25: { rawTf: 4, idf: 2.1, saturation: 0.8, termScore: 3.2 },
      rank: { rawTf: 1, idf: 0.9, saturation: 0.5, termScore: 0.4 },
      'PHRASE:bm25 rank': { rawTf: 1, idf: 1, saturation: 1, termScore: 1 },
    },
    bm25Rank: 3,
    semanticRank: 1,
    semanticScore: 0.71,
    fusionContributions: { bm25: 0.2, semantic: 0.6 },
    firstStageRank: 5,
    rerankScore: 7.5,
    clickBoost: 0.3,
  }, { fusion: 'convex(alpha=0.60)' });

  const text = reasons.join(' | ');
  assert.match(text, /exact phrase "bm25 rank"/);
  assert.match(text, /search words: bm25, rank/);
  assert.match(text, /"bm25" appears 4 times/);
  assert.match(text, /keyword search ranked it #3 and meaning-based search ranked it #1/);
  assert.match(text, /75% of its hybrid score came from meaning/);
  assert.match(text, /moved it up from #5 to #2/);
  assert.match(text, /often opened this result/);
  assert.match(text, /meaning 60% and keywords 40%/);
});

test('explainResult - semantic-only and empty hits', () => {
  const reasons = buildReasons({ rank: 1, semanticRank: 2, semanticScore: 0.5 });
  assert.equal(reasons.length, 1);
  assert.match(reasons[0], /doesn't use your exact words/);
  assert.deepEqual(buildReasons(null), []);
});

test('explainResult - shows the words the user typed, not index stems', async () => {
  const { displayTerm } = await import('../src/utils/explainResult.js');
  assert.equal(displayTerm('engin', 'how do search engines rank pages'), 'engines');
  assert.equal(displayTerm('rank', 'how do search engines rank pages'), 'rank');
  assert.equal(displayTerm('xyz', 'other words'), 'xyz');
  const reasons = buildReasons({ rank: 1, matchedTerms: ['engin', 'search'] }, { query: 'Search engines' });
  assert.match(reasons[0], /search words: engines, search/);
});
