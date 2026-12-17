package com.searchforge.answer;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ClaudeAnswerGenerator Citation Assembly Tests")
class ClaudeAnswerGeneratorTest {

    private static final List<AnswerSource> SOURCES = List.of(
            new AnswerSource(1, 11L, "Doc A", "https://a.example", "Alpha text."),
            new AnswerSource(2, 22L, "Doc B", "https://b.example", "Beta text."));

    @Test
    @DisplayName("Maps cited spans to [n] markers placed before trailing whitespace")
    void assemblesMarkers() {
        List<ClaudeAnswerGenerator.CitedSpan> spans = List.of(
                new ClaudeAnswerGenerator.CitedSpan("BM25 ranks documents. ", List.of(
                        new ClaudeAnswerGenerator.SpanCitation(0, "Alpha text."))),
                new ClaudeAnswerGenerator.CitedSpan("It saturates term frequency.", List.of(
                        new ClaudeAnswerGenerator.SpanCitation(1, "Beta text."),
                        new ClaudeAnswerGenerator.SpanCitation(0, "Alpha text."))));

        GeneratedAnswer answer = ClaudeAnswerGenerator.assemble(spans, SOURCES, "claude-opus-5-5");

        assertEquals("BM25 ranks documents. [1] It saturates term frequency. [2] [1]", answer.answer());
        assertEquals("claude", answer.provider());
        assertEquals("claude-opus-5-5", answer.model());
        assertEquals(2, answer.citations().size(), "Duplicate (source, quote) pairs are collapsed");
        assertEquals(22L, answer.citations().get(1).docId());
    }

    @Test
    @DisplayName("Ignores out-of-range document indices and uncited spans")
    void ignoresInvalidCitations() {
        List<ClaudeAnswerGenerator.CitedSpan> spans = List.of(
                new ClaudeAnswerGenerator.CitedSpan("Plain text.", List.of()),
                new ClaudeAnswerGenerator.CitedSpan(" More.", List.of(new ClaudeAnswerGenerator.SpanCitation(7, "x"))));

        GeneratedAnswer answer = ClaudeAnswerGenerator.assemble(spans, SOURCES, "m");
        assertEquals("Plain text. More.", answer.answer());
        assertTrue(answer.citations().isEmpty());
    }

    @Test
    @DisplayName("Generator is not auto-selected without credentials and never builds a client eagerly")
    void lazyClient() {
        ClaudeAnswerGenerator generator = new ClaudeAnswerGenerator(new AnswerProperties(), () -> {
            throw new AssertionError("Client must not be created until a generative request is made");
        });
        assertEquals("claude", generator.name());
        assertTrue(generator.generate("q", List.of()).answer().isEmpty());
    }
}
