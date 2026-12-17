package com.searchforge.answer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ExtractiveAnswerGenerator Unit Tests")
class ExtractiveAnswerGeneratorTest {

    private final ExtractiveAnswerGenerator generator = new ExtractiveAnswerGenerator();

    private static final List<AnswerSource> SOURCES = List.of(
            new AnswerSource(1, 10L, "BM25", "https://example.com/bm25",
                    "Okapi BM25 is a ranking function used by search engines to estimate document relevance. "
                            + "It was developed in the 1970s and 1980s. The weather was nice that day."),
            new AnswerSource(2, 20L, "Crawlers", "https://example.com/crawler",
                    "A web crawler systematically browses the web to discover pages. "
                            + "Search engines rank documents after crawling them with BM25 style ranking functions."));

    @Test
    @DisplayName("Builds an answer from query-relevant sentences with [n] markers and verbatim quotes")
    void buildsCitedAnswer() {
        GeneratedAnswer answer = generator.generate("what is the BM25 ranking function", SOURCES);

        assertEquals("extractive", answer.provider());
        assertFalse(answer.answer().isBlank());
        assertTrue(answer.answer().contains("[1]"), answer.answer());
        assertFalse(answer.answer().contains("weather"), "Irrelevant sentences must be excluded");
        assertFalse(answer.citations().isEmpty());
        for (AnswerCitation citation : answer.citations()) {
            AnswerSource source = SOURCES.get(citation.sourceIndex() - 1);
            assertTrue(source.text().contains(citation.quote()), "Quote must be verbatim from its source");
            assertEquals(source.docId(), citation.docId());
        }
    }

    @Test
    @DisplayName("Drops weak single-term matches from lower-ranked sources")
    void dropsWeakMatchesFromLowerSources() {
        List<AnswerSource> sources = List.of(
                new AnswerSource(1, 1L, "ML", "https://a", "Machine learning models learn patterns from training data."),
                new AnswerSource(2, 2L, "PC", "https://b", "A computer is an electronic machine that stores digital data."));
        GeneratedAnswer answer = generator.generate("machine learning", sources);
        assertTrue(answer.answer().contains("[1]"));
        assertFalse(answer.answer().contains("[2]"), answer.answer());
    }

    @Test
    @DisplayName("Returns an empty answer when nothing in the sources matches the query")
    void emptyWhenNoMatch() {
        GeneratedAnswer answer = generator.generate("quantum chromodynamics", SOURCES);
        assertTrue(answer.answer().isEmpty());
        assertTrue(answer.citations().isEmpty());
    }

    @Test
    @DisplayName("Handles empty sources and stop-word-only queries safely")
    void handlesDegenerateInput() {
        assertTrue(generator.generate("bm25", List.of()).answer().isEmpty());
        assertTrue(generator.generate("what is the", SOURCES).answer().isEmpty());
    }
}
