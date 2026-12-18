package com.searchforge.answer;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;
import com.searchforge.search.hybrid.HybridSearchService;
import com.searchforge.search.hybrid.SearchMode;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

@DisplayName("AnswerService RAG Pipeline Tests")
class AnswerServiceTest {

    private HybridSearchService search;
    private CrawledDocumentRepository repository;
    private AnswerProperties properties;

    @BeforeEach
    void setUp() {
        search = mock(HybridSearchService.class);
        repository = mock(CrawledDocumentRepository.class);
        properties = new AnswerProperties();

        HybridCandidate candidate = new HybridCandidate(5L, 1.0, 1, 1.0, null, 1, null, null, List.of(), Map.of());
        when(search.search(anyString(), any(), anyInt()))
                .thenReturn(HybridSearchResult.of("bm25", SearchMode.HYBRID, List.of(candidate)));

        CrawledDocument doc = mock(CrawledDocument.class);
        when(doc.getId()).thenReturn(5L);
        when(doc.getTitle()).thenReturn("BM25");
        when(doc.getUrl()).thenReturn("https://example.com/bm25");
        when(doc.getDomain()).thenReturn("example.com");
        when(doc.getCleanText()).thenReturn("BM25 is a probabilistic ranking function for search engines.");
        when(repository.findAllById(any())).thenReturn(List.of(doc));
    }

    private static AnswerGenerator generative(boolean available, RuntimeException failure) {
        return generative("claude", true, available, failure);
    }

    private static AnswerGenerator generative(String name, boolean free, boolean available, RuntimeException failure) {
        return new AnswerGenerator() {
            public String name() { return name; }
            public boolean isFree() { return free; }
            public boolean isAvailable() { return available; }
            public GeneratedAnswer generate(String query, List<AnswerSource> sources) {
                if (failure != null) throw failure;
                return new GeneratedAnswer("Generated [1]", List.of(), name, "model", false, null);
            }
        };
    }

    @Test
    @DisplayName("Auto mode uses the generative provider when it is available")
    void autoUsesGenerative() {
        AnswerService service = new AnswerService(search, repository, generative(true, null),
                new ExtractiveAnswerGenerator(), properties);

        AnswerService.AnswerResult result = service.answer("bm25 ranking", SearchMode.HYBRID, 5);
        assertEquals("claude", result.answer().provider());
        assertEquals(1, result.sources().size());
        assertEquals(1, result.sources().get(0).index());
    }

    @Test
    @DisplayName("Auto mode uses extractive answers when no credentials are configured")
    void autoUsesExtractiveWithoutCredentials() {
        AnswerService service = new AnswerService(search, repository, generative(false, null),
                new ExtractiveAnswerGenerator(), properties);

        GeneratedAnswer answer = service.answer("bm25 ranking", SearchMode.HYBRID, 5).answer();
        assertEquals("extractive", answer.provider());
        assertFalse(answer.fallback());
        assertTrue(answer.answer().contains("[1]"));
    }

    @Test
    @DisplayName("Generative failures degrade to extractive answers with a fallback reason")
    void failureFallsBack() {
        properties.setProvider("claude");
        AnswerService service = new AnswerService(search, repository,
                generative(true, new IllegalStateException("boom")), new ExtractiveAnswerGenerator(), properties);

        GeneratedAnswer answer = service.answer("bm25 ranking", SearchMode.HYBRID, 5).answer();
        assertEquals("extractive", answer.provider());
        assertTrue(answer.fallback());
        assertNotNull(answer.fallbackReason());
    }

    @Test
    @DisplayName("No retrieved documents yields an empty answer without calling any generator")
    void noSources() {
        when(search.search(anyString(), any(), anyInt()))
                .thenReturn(HybridSearchResult.of("x", SearchMode.HYBRID, List.of()));
        AnswerGenerator mustNotRun = new AnswerGenerator() {
            public String name() { return "claude"; }
            public boolean isAvailable() { return true; }
            public GeneratedAnswer generate(String query, List<AnswerSource> sources) {
                throw new AssertionError("Generator must not be called without sources");
            }
        };
        AnswerService service = new AnswerService(search, repository, mustNotRun,
                new ExtractiveAnswerGenerator(), properties);

        AnswerService.AnswerResult result = service.answer("nothing", SearchMode.HYBRID, 5);
        assertTrue(result.sources().isEmpty());
        assertTrue(result.answer().answer().isEmpty());
    }

    @Test
    @DisplayName("Auto never selects a paid generator, even when it is configured and available")
    void autoSkipsPaidGenerators() {
        AnswerService service = new AnswerService(search, repository,
                List.of(generative("ollama", true, false, null), generative("claude", false, true, null)),
                new ExtractiveAnswerGenerator(), properties);
        assertEquals("extractive", service.answer("bm25 ranking", SearchMode.HYBRID, 5).answer().provider());
        assertEquals("extractive", service.activeProvider());
    }

    @Test
    @DisplayName("Auto prefers the first available free generator; an explicit provider name selects that one")
    void selection() {
        List<AnswerGenerator> generators =
                List.of(generative("ollama", true, true, null), generative("claude", false, true, null));
        AnswerService service = new AnswerService(search, repository, generators, new ExtractiveAnswerGenerator(), properties);
        assertEquals("ollama", service.answer("bm25 ranking", SearchMode.HYBRID, 5).answer().provider());

        properties.setProvider("claude");
        assertEquals("claude", service.answer("bm25 ranking", SearchMode.HYBRID, 5).answer().provider());
        properties.setProvider("extractive");
        assertEquals("extractive", service.answer("bm25 ranking", SearchMode.HYBRID, 5).answer().provider());
    }

    @Test
    @DisplayName("Answers only cite sources that pass the active site filter")
    void respectsFilters() {
        AnswerService service = new AnswerService(search, repository, List.of(), new ExtractiveAnswerGenerator(), properties);
        assertEquals(1, service.answer("bm25 ranking", SearchMode.HYBRID, 5,
                com.searchforge.search.facet.SearchFilters.of(List.of("example.com"), null)).sources().size());
        AnswerService.AnswerResult none = service.answer("bm25 ranking", SearchMode.HYBRID, 5,
                com.searchforge.search.facet.SearchFilters.of(List.of("other.org"), null));
        assertTrue(none.sources().isEmpty());
        assertTrue(none.answer().answer().isEmpty());
    }
}
