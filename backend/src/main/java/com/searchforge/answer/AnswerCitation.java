package com.searchforge.answer;

/**
 * A citation linking part of a generated answer back to the exact supporting passage in a source document.
 *
 * @param sourceIndex 1-based index of the cited source (matches the [n] marker in the answer text)
 * @param quote       the supporting passage taken verbatim from the source
 */
public record AnswerCitation(int sourceIndex, long docId, String title, String url, String quote) {
}
