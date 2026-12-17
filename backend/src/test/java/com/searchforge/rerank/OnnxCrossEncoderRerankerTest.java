package com.searchforge.rerank;

import com.searchforge.semantic.tokenizer.WordPieceTokenizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@DisplayName("ONNX Cross-Encoder Reranker Tests (real model)")
class OnnxCrossEncoderRerankerTest {

    private static OnnxCrossEncoderReranker reranker() {
        RerankProperties properties = new RerankProperties();
        String path = properties.resolveModelPath();
        assumeTrue(!path.isBlank() && new File(path).isFile(), "Cross-encoder model not downloaded");
        return new OnnxCrossEncoderReranker(properties, new WordPieceTokenizer("classpath:models/vocab.txt"));
    }

    @Test
    @DisplayName("Scores a relevant passage well above an off-topic one")
    void relevantBeatsIrrelevant() throws Exception {
        try (OnnxCrossEncoderReranker reranker = reranker()) {
            float[] scores = reranker.score("how do web crawlers respect robots.txt", List.of(
                    "Polite web crawlers download robots.txt first and skip any path the site disallows for their user agent.",
                    "The Mediterranean diet emphasizes olive oil, vegetables, legumes and fish."));
            assertEquals(2, scores.length);
            assertTrue(scores[0] > scores[1] + 3.0f,
                    "Expected a large logit margin, got " + scores[0] + " vs " + scores[1]);
        }
    }

    @Test
    @DisplayName("Keeps input order, handles long passages and empty input")
    void orderAndTruncation() throws Exception {
        try (OnnxCrossEncoderReranker reranker = reranker()) {
            String longPassage = "BM25 is a ranking function. ".repeat(400);
            float[] scores = reranker.score("what is bm25", List.of("Unrelated cooking recipe text.", longPassage));
            assertEquals(2, scores.length);
            assertTrue(scores[1] > scores[0]);
            assertEquals(0, reranker.score("q", List.of()).length);
            assertTrue(reranker.isAvailable());
        }
    }
}
