package com.searchforge.rerank;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;
import com.searchforge.search.hybrid.SearchMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

@DisplayName("RerankingService Two-Stage Ranking Tests")
class RerankingServiceTest {

    private CrawledDocumentRepository repository;
    private RerankProperties properties;
    private HybridSearchResult firstStage;

    @BeforeEach
    void setUp() {
        repository = mock(CrawledDocumentRepository.class);
        properties = new RerankProperties();
        properties.setDepth(3);

        List<HybridCandidate> candidates = new ArrayList<>();
        List<CrawledDocument> docs = new ArrayList<>();
        for (long id = 1; id <= 5; id++) {
            candidates.add(new HybridCandidate(id, 1.0 / id, (int) id, null, null, null, null, null, List.of(), Map.of()));
            CrawledDocument doc = mock(CrawledDocument.class);
            when(doc.getId()).thenReturn(id);
            when(doc.getTitle()).thenReturn("Doc " + id);
            when(doc.getCleanText()).thenReturn("text " + id);
            docs.add(doc);
        }
        when(repository.findAllById(any())).thenReturn(docs);
        firstStage = HybridSearchResult.of("q", SearchMode.HYBRID, candidates);
    }

    /** Scores passages by the document number in their text, so doc 3 > doc 2 > doc 1. */
    private static Reranker byDocNumber() {
        return new Reranker() {
            public String name() { return "fake"; }
            public boolean isAvailable() { return true; }
            public float[] score(String query, List<String> passages) {
                float[] s = new float[passages.size()];
                for (int i = 0; i < s.length; i++) s[i] = Float.parseFloat(passages.get(i).replaceAll("\\D+", " ").trim().split(" ")[0]);
                return s;
            }
        };
    }

    @Test
    @DisplayName("Reorders only the top-depth block, keeps the tail, and renumbers ranks")
    void reordersHead() {
        RerankingService service = new RerankingService(byDocNumber(), repository, properties);
        RerankingService.RerankOutcome outcome = service.rerank("q", firstStage);

        assertTrue(outcome.applied());
        assertEquals(List.of(3L, 2L, 1L, 4L, 5L), outcome.result().candidates().stream().map(HybridCandidate::docId).toList());
        assertEquals(List.of(1, 2, 3, 4, 5), outcome.result().candidates().stream().map(HybridCandidate::rank).toList());
        assertEquals(3, outcome.rerankScores().size());
        assertEquals(3, outcome.firstStageRanks().get(3L));
        assertEquals("fake", outcome.note());
    }

    @Test
    @DisplayName("Model failures return the first-stage ranking unchanged")
    void failureKeepsFirstStage() {
        Reranker failing = new Reranker() {
            public String name() { return "broken"; }
            public boolean isAvailable() { return true; }
            public float[] score(String q, List<String> p) { throw new IllegalStateException("onnx error"); }
        };
        RerankingService.RerankOutcome outcome = new RerankingService(failing, repository, properties).rerank("q", firstStage);
        assertFalse(outcome.applied());
        assertSame(firstStage, outcome.result());
        assertTrue(outcome.note().contains("onnx error"));
    }

    @Test
    @DisplayName("Unavailable or disabled reranker is skipped with an explanation")
    void unavailableSkips() {
        Reranker missing = new Reranker() {
            public String name() { return "missing"; }
            public boolean isAvailable() { return false; }
            public float[] score(String q, List<String> p) { throw new AssertionError("must not run"); }
        };
        assertFalse(new RerankingService(missing, repository, properties).rerank("q", firstStage).applied());

        properties.setEnabled(false);
        assertFalse(new RerankingService(byDocNumber(), repository, properties).rerank("q", firstStage).applied());
    }
}
