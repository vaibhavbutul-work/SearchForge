import test from 'node:test';
import assert from 'node:assert/strict';
import { nextResultAction, mergeSuggestions, RESULT_SHORTCUTS } from '../src/utils/resultNavigation.js';
import { resolveTheme } from '../src/utils/theme.js';

test('result navigation - j/k move and clamp, Enter/e need a selection', () => {
  assert.deepEqual(nextResultAction('j', -1, 3), { index: 0, action: null });
  assert.deepEqual(nextResultAction('ArrowDown', 2, 3), { index: 2, action: null });
  assert.deepEqual(nextResultAction('k', 0, 3), { index: 0, action: null });
  assert.deepEqual(nextResultAction('k', 2, 3), { index: 1, action: null });
  assert.equal(nextResultAction('j', -1, 0), null);
  assert.equal(nextResultAction('Enter', -1, 3), null);
  assert.deepEqual(nextResultAction('Enter', 1, 3), { index: 1, action: 'open' });
  assert.deepEqual(nextResultAction('o', 1, 3), { index: 1, action: 'open' });
  assert.deepEqual(nextResultAction('e', 0, 3), { index: 0, action: 'explain' });
  assert.deepEqual(nextResultAction('?', -1, 0), { index: -1, action: 'help' });
  assert.equal(nextResultAction('x', 0, 3), null);
  assert.ok(RESULT_SHORTCUTS.length >= 6);
});

test('typeahead - history matches first, no duplicates, no echo of typed text', () => {
  const items = mergeSuggestions(
    'search eng',
    ['search engines ranking', 'java threads', 'Search Engines Ranking'],
    ['search engines', 'search engine', 'search eng', 'search engines ranking'],
  );
  assert.deepEqual(items, [
    { value: 'search engines ranking', source: 'history' },
    { value: 'search engines', source: 'suggestion' },
    { value: 'search engine', source: 'suggestion' },
  ]);
  assert.equal(mergeSuggestions('a', [], Array.from({ length: 20 }, (_, i) => `a${i}`), 5).length, 5);
  assert.deepEqual(mergeSuggestions('x', [], [{ term: 'xml' }]), [{ value: 'xml', source: 'suggestion' }]);
});

test('theme - stored choice wins, otherwise follows the OS', () => {
  assert.equal(resolveTheme('dark', false), 'dark');
  assert.equal(resolveTheme('light', true), 'light');
  assert.equal(resolveTheme(null, true), 'dark');
  assert.equal(resolveTheme('bogus', false), 'light');
});
