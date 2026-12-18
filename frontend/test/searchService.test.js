import test from 'node:test';
import assert from 'node:assert/strict';
import { searchService } from '../src/services/search/searchService.js';
import apiClient from '../src/services/api/apiClient.js';

test('SearchService - search mode routing and API parameters', async (t) => {
  let capturedUrl = '';
  let capturedConfig = {};

  // Mock apiClient.get
  apiClient.get = async (url, config) => {
    capturedUrl = url;
    capturedConfig = config;
    return {
      query: config.params?.q || '',
      mode: config.params?.mode || 'hybrid',
      totalHits: 1,
      returnedHits: 1,
      executionTimeMs: 15,
      results: [
        {
          docId: 42,
          documentId: 42,
          url: 'https://example.com/java',
          title: 'Java Concurrency',
          domain: 'example.com',
          snippet: 'Java virtual threads...',
          highlightedSnippet: 'Java <mark>virtual</mark> threads...',
          score: 0.0325,
          rank: 1,
          finalRank: 1,
          bm25Score: 5.4,
          semanticScore: 0.88,
          bm25Rank: 1,
          semanticRank: 2,
          rrfScore: 0.0325,
          matchedTerms: ['java', 'virtual'],
        },
      ],
    };
  };

  await t.test('routes hybrid mode correctly to /api/v1/search?mode=hybrid', async () => {
    const res = await searchService.search('virtual threads', { mode: 'hybrid', limit: 10, explain: true });
    assert.equal(capturedUrl, '/api/v1/search');
    assert.equal(capturedConfig.params.q, 'virtual threads');
    assert.equal(capturedConfig.params.mode, 'hybrid');
    assert.equal(capturedConfig.params.limit, 10);
    assert.equal(capturedConfig.params.explain, true);

    assert.equal(res.mode, 'hybrid');
    assert.equal(res.results.length, 1);
    const hit = res.results[0];
    assert.equal(hit.docId, 42);
    assert.equal(hit.documentId, 42);
    assert.equal(hit.bm25Score, 5.4);
    assert.equal(hit.semanticScore, 0.88);
    assert.equal(hit.bm25Rank, 1);
    assert.equal(hit.semanticRank, 2);
    assert.equal(hit.rrfScore, 0.0325);
  });

  await t.test('routes semantic mode correctly to /api/v1/search?mode=semantic', async () => {
    await searchService.search('concurrency models', { mode: 'semantic', limit: 5 });
    assert.equal(capturedUrl, '/api/v1/search');
    assert.equal(capturedConfig.params.mode, 'semantic');
    assert.equal(capturedConfig.params.limit, 5);
  });

  await t.test('routes lexical and legacy ranked mode to /api/v1/search?mode=lexical', async () => {
    await searchService.search('java memory', { mode: 'lexical', limit: 8 });
    assert.equal(capturedUrl, '/api/v1/search');
    assert.equal(capturedConfig.params.mode, 'lexical');

    await searchService.search('java memory', { mode: 'ranked', limit: 8 });
    assert.equal(capturedUrl, '/api/v1/search');
    assert.equal(capturedConfig.params.mode, 'lexical');
  });

  await t.test('routes boolean mode to /api/v1/search/ranked-boolean', async () => {
    await searchService.search('java AND threads', { mode: 'boolean', limit: 10 });
    assert.equal(capturedUrl, '/api/v1/search/ranked-boolean');
    assert.equal(capturedConfig.params.q, 'java AND threads');
  });

  await t.test('routes filtered mode to /api/v1/search/filtered', async () => {
    await searchService.search('java', { mode: 'filtered', filter: 'NOT reactive', limit: 10 });
    assert.equal(capturedUrl, '/api/v1/search/filtered');
    assert.equal(capturedConfig.params.q, 'java');
    assert.equal(capturedConfig.params.filter, 'NOT reactive');
  });

  await t.test('normalizes fallback and degradation telemetry from backend', async () => {
    apiClient.get = async () => ({
      query: 'deep learning',
      mode: 'lexical',
      fallback: true,
      fallbackReason: 'Dense vector memory exhausted; degraded to lexical BM25',
      totalHits: 0,
      returnedHits: 0,
      executionTimeMs: 5,
      results: [],
    });

    const res = await searchService.search('deep learning', { mode: 'hybrid' });
    assert.equal(res.mode, 'lexical');
    assert.equal(res.fallback, true);
    assert.equal(res.fallbackReason, 'Dense vector memory exhausted; degraded to lexical BM25');
  });

  await t.test('handles empty and whitespace query safely', async () => {
    const res = await searchService.search('   ');
    assert.equal(res.totalHits, 0);
    assert.equal(res.results.length, 0);
  });
});

test('SearchService - cited answer retrieval and segment parsing', async (t) => {
  let capturedUrl = '';
  let capturedConfig = {};
  apiClient.get = async (url, config) => {
    capturedUrl = url;
    capturedConfig = config;
    return {
      query: 'bm25',
      answer: 'BM25 ranks documents [1] using term saturation [2].',
      hasAnswer: true,
      provider: 'extractive',
      citations: [{ sourceIndex: 1, docId: 7, title: 'A', url: 'https://a', quote: 'q1' }],
      sources: [{ index: 1, docId: 7, title: 'A', url: 'https://a' }, { index: 2, docId: 8, title: 'B', url: 'https://b' }],
      latencyMs: 12,
    };
  };

  await t.test('calls /api/v1/search/answer with mode and sources', async () => {
    await searchService.getAnswer('bm25', { mode: 'lexical', sources: 3 });
    assert.equal(capturedUrl, '/api/v1/search/answer');
    assert.equal(capturedConfig.params.mode, 'lexical');
    assert.equal(capturedConfig.params.sources, 3);
  });

  await t.test('splits answer into text and citation segments', async () => {
    const answer = await searchService.getAnswer('bm25');
    assert.deepEqual(answer.segments.filter((s) => s.type === 'cite').map((s) => s.index), [1, 2]);
    assert.equal(answer.segments.filter((s) => s.type === 'text').map((s) => s.text).join(''),
      'BM25 ranks documents  using term saturation .');
    assert.equal(answer.hasAnswer, true);
  });

  await t.test('returns null for boolean modes and empty queries', async () => {
    assert.equal(await searchService.getAnswer('java AND threads', { mode: 'boolean' }), null);
    assert.equal(await searchService.getAnswer('   '), null);
  });
});

test('SearchService - cross-encoder rerank flag and fields', async () => {
  let capturedConfig = {};
  apiClient.get = async (url, config) => {
    capturedConfig = config;
    return {
      query: 'q',
      mode: 'hybrid',
      reranker: 'ms-marco-MiniLM-L-6-v2',
      results: [{ docId: 7, url: 'https://a.example/x', title: 'X', rank: 1, rerankScore: 8.25, firstStageRank: 4 }],
    };
  };

  const res = await searchService.search('q', { mode: 'hybrid', rerank: true });
  assert.equal(capturedConfig.params.rerank, true);
  assert.equal(res.reranker, 'ms-marco-MiniLM-L-6-v2');
  assert.equal(res.results[0].rerankScore, 8.25);
  assert.equal(res.results[0].firstStageRank, 4);

  await searchService.search('q', { mode: 'hybrid' });
  assert.equal(capturedConfig.params.rerank, undefined, 'rerank omitted unless requested');
});

test('SearchService - recordClick posts a keepalive click event and never throws', async () => {
  const calls = [];
  const originalFetch = globalThis.fetch;
  globalThis.fetch = async (url, init) => { calls.push({ url, init }); return { ok: true }; };
  try {
    searchService.recordClick('  zebra fish ', 42, 3);
    assert.equal(calls.length, 1);
    assert.ok(calls[0].url.endsWith('/api/v1/feedback/click'));
    assert.equal(calls[0].init.method, 'POST');
    assert.equal(calls[0].init.keepalive, true);
    assert.deepEqual(JSON.parse(calls[0].init.body), { query: 'zebra fish', docId: 42, position: 3 });

    searchService.recordClick('', 42, 3);
    searchService.recordClick('q', null, 3);
    assert.equal(calls.length, 1, 'invalid clicks are not sent');

    globalThis.fetch = () => { throw new Error('offline'); };
    assert.doesNotThrow(() => searchService.recordClick('q', 1, 1));
  } finally {
    globalThis.fetch = originalFetch;
  }
});

test('SearchService - facet filters are sent and facets returned', async () => {
  let captured = {};
  apiClient.get = async (url, config) => {
    captured = config;
    return {
      query: 'q', mode: 'hybrid', results: [],
      facets: { domain: [{ value: 'a.com', label: 'a.com', count: 3, selected: true }], age: [] },
    };
  };
  const res = await searchService.search('q', { mode: 'hybrid', domains: ['a.com', 'b.org'], maxAgeDays: 30, facets: true });
  assert.equal(captured.params.domain, 'a.com,b.org');
  assert.equal(captured.params.maxAgeDays, 30);
  assert.equal(captured.params.facets, true);
  assert.equal(res.facets.domain[0].count, 3);

  await searchService.search('q', { mode: 'hybrid' });
  assert.equal(captured.params.domain, undefined);
  assert.equal(captured.params.facets, undefined);
});
