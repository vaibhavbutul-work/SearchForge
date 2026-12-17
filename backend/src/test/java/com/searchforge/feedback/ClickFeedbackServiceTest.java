package com.searchforge.feedback;

import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;
import com.searchforge.search.hybrid.SearchMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.*;

@DisplayName("ClickFeedbackService recording and re-ranking")
class ClickFeedbackServiceTest {

    private ClickEventRepository repository;
    private CrawledDocumentRepository documents;
    private FeedbackProperties properties;
    private ClickFeedbackService service;
    private HybridSearchResult firstStage;

    @BeforeEach
    void setUp() {
        repository = mock(ClickEventRepository.class);
        documents = mock(CrawledDocumentRepository.class);
        when(documents.existsById(anyLong())).thenAnswer(inv -> (Long) inv.getArgument(0) <= 10);
        properties = new FeedbackProperties();
        service = new ClickFeedbackService(repository, documents, properties,
                Clock.fixed(Instant.parse("2026-06-01T00:00:00Z"), ZoneOffset.UTC));

        List<HybridCandidate> candidates = new ArrayList<>();
        for (long id = 1; id <= 5; id++) {
            candidates.add(new HybridCandidate(id, 1.0 / id, (int) id, null, null, null, null, null, List.of(), Map.of()));
        }
        firstStage = HybridSearchResult.of("q", SearchMode.HYBRID, candidates);
    }

    private List<Long> order(HybridSearchResult result) {
        return result.candidates().stream().map(HybridCandidate::docId).toList();
    }

    @Test
    @DisplayName("Validates input, rejects unknown documents and deduplicates per client")
    void recordingGuards() {
        assertEquals(ClickFeedbackService.RecordResult.INVALID, service.recordClick("  ", 1, 1, "a"));
        assertEquals(ClickFeedbackService.RecordResult.INVALID, service.recordClick("q", 1, 0, "a"));
        assertEquals(ClickFeedbackService.RecordResult.UNKNOWN_DOCUMENT, service.recordClick("q", 99, 1, "a"));

        assertEquals(ClickFeedbackService.RecordResult.RECORDED, service.recordClick("Q!", 3, 3, "a"));
        assertEquals(ClickFeedbackService.RecordResult.DUPLICATE, service.recordClick("q", 3, 3, "a"));
        assertEquals(ClickFeedbackService.RecordResult.RECORDED, service.recordClick("q", 3, 3, "b"));
        verify(repository, times(2)).save(any(ClickEvent.class));

        properties.setEnabled(false);
        assertEquals(ClickFeedbackService.RecordResult.DISABLED, service.recordClick("q", 3, 3, "c"));
    }

    @Test
    @DisplayName("One click does not reorder; consistent clicks from several users promote a lower result")
    void evidenceThresholds() {
        service.recordClick("q", 2, 2, "u1");
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), order(service.apply("q", firstStage).result()),
                "one click is weak evidence");

        service.recordClick("q", 4, 4, "u1");
        service.recordClick("q", 4, 4, "u2");
        List<Long> partial = order(service.apply("q", firstStage).result());
        assertTrue(partial.indexOf(4L) > 0 && partial.indexOf(4L) < 3, "two users lift doc 4 part way: " + partial);

        service.recordClick("q", 4, 4, "u3");
        service.recordClick("q", 4, 4, "u4");
        ClickFeedbackService.FeedbackOutcome outcome = service.apply("q", firstStage);
        assertEquals(4L, order(outcome.result()).get(0), "four users choosing rank 4 promote it to the top");
        assertTrue(outcome.boosts().get(4L) > outcome.boosts().get(2L));
        assertEquals(List.of(1, 2, 3, 4, 5), outcome.result().candidates().stream().map(HybridCandidate::rank).toList());
    }

    @Test
    @DisplayName("Clicks only affect their own query and never add documents")
    void scopedToQuery() {
        for (int u = 0; u < 5; u++) {
            service.recordClick("other query", 5, 5, "user" + u);
        }
        assertFalse(service.hasFeedback("q"));
        assertSame(firstStage, service.apply("q", firstStage).result());

        for (int u = 0; u < 5; u++) {
            service.recordClick("q", 9, 1, "user" + u);
        }
        assertEquals(5, service.apply("q", firstStage).result().candidates().size());
        assertEquals(List.of(1L, 2L, 3L, 4L, 5L), order(service.apply("q", firstStage).result()));
    }

    @Test
    @DisplayName("Rebuilds the model from stored history on startup")
    void loadsHistory() {
        when(repository.findByCreatedAtAfterOrderByCreatedAtAsc(any())).thenReturn(List.of(
                new ClickEvent("q", 3, 3, Instant.parse("2026-05-30T00:00:00Z")),
                new ClickEvent("q", 3, 3, Instant.parse("2026-05-31T00:00:00Z"))));
        service.loadHistory();
        assertTrue(service.hasFeedback("q"));
        assertEquals(2, service.stats().totalClicks());
        assertEquals(Map.of("q", 2), service.stats().topQueries());
    }
}
