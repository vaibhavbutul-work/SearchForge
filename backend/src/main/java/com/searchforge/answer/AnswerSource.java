package com.searchforge.answer;

/**
 * A retrieved document handed to an answer generator. {@code index} is the 1-based citation number shown to users.
 */
public record AnswerSource(int index, long docId, String title, String url, String text) {
}
