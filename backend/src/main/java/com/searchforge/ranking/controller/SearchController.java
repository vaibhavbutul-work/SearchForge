package com.searchforge.ranking.controller;

import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.indexer.index.InvertedIndex;
import com.searchforge.query.snippet.service.SnippetGeneratorService;
import com.searchforge.query.spelling.dto.QuerySuggestionResponse;
import com.searchforge.query.spelling.service.SpellingCorrectionService;
import com.searchforge.query.synonym.service.SynonymExpansionService;
import com.searchforge.ranking.dto.RankedSearchResponse;
import com.searchforge.ranking.retrieval.RankedBooleanQueryEngine;
import com.searchforge.ranking.retrieval.RankedRetrievalEngine;
import com.searchforge.ranking.retrieval.RankedSearchResult;
import com.searchforge.ranking.scorer.Bm25TermScorer;
import com.searchforge.ranking.weight.IdfCalculator;
import com.searchforge.search.hybrid.HybridSearchResult;
import com.searchforge.search.hybrid.HybridSearchService;
import com.searchforge.search.hybrid.SearchMode;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.*;

/**
 * Production REST controller exposing multi-modal search (lexical BM25, dense semantic,
 * and hybrid RRF retrieval), ranked Boolean retrieval, and filtered relevance search enriched with query intelligence:
 * 1. Automatic spelling error detection and didYouMean suggestions.
 * 2. Query expansion via synonym dictionaries.
 * 3. Dynamic relevant snippet generation with XSS-safe &lt;mark&gt; highlighting.
 * 4. Multi-modal rank fusion explainability and graceful degradation telemetry.
 */
@RestController
@RequestMapping("/api/v1/search")
public class SearchController {

    public static final int MAX_QUERY_LENGTH = 500;

    private final RankedRetrievalEngine rankedRetrievalEngine;
    private final RankedBooleanQueryEngine rankedBooleanQueryEngine;
    private final CrawledDocumentRepository crawledDocumentRepository;
    private final InvertedIndex invertedIndex;
    private final IdfCalculator idfCalculator;
    private final Bm25TermScorer termScorer;
    private final SpellingCorrectionService spellingCorrectionService;
    private final SynonymExpansionService synonymExpansionService;
    private final SnippetGeneratorService snippetGeneratorService;
    private final HybridSearchService hybridSearchService;
    private final SearchResponseAssembler assembler;
    private final HybridResultPipeline pipeline;
    private com.searchforge.rerank.RerankingService rerankingService;
    private com.searchforge.feedback.ClickFeedbackService clickFeedbackService;
    private com.searchforge.search.fusion.ConfiguredFusionEngine configuredFusionEngine;

    @Autowired(required = false)
    public void setConfiguredFusionEngine(com.searchforge.search.fusion.ConfiguredFusionEngine configuredFusionEngine) {
        this.configuredFusionEngine = configuredFusionEngine;
    }

    /** Optional click-feedback learning; re-orders results for queries that have click history. */
    @Autowired(required = false)
    public void setClickFeedbackService(com.searchforge.feedback.ClickFeedbackService clickFeedbackService) {
        this.clickFeedbackService = clickFeedbackService;
        if (pipeline != null) {
            pipeline.setClickFeedbackService(clickFeedbackService);
        }
    }

    /** Optional second-stage cross-encoder reranker (setter injection keeps existing constructors stable). */
    @Autowired(required = false)
    public void setRerankingService(com.searchforge.rerank.RerankingService rerankingService) {
        this.rerankingService = rerankingService;
        if (pipeline != null) {
            pipeline.setRerankingService(rerankingService);
        }
    }

    public SearchController(RankedRetrievalEngine rankedRetrievalEngine,
                            RankedBooleanQueryEngine rankedBooleanQueryEngine,
                            CrawledDocumentRepository crawledDocumentRepository,
                            InvertedIndex invertedIndex,
                            @Qualifier("bm25IdfCalculator") IdfCalculator idfCalculator,
                            Bm25TermScorer termScorer) {
        this(rankedRetrievalEngine, rankedBooleanQueryEngine, crawledDocumentRepository,
                invertedIndex, idfCalculator, termScorer, null, null, null, null);
    }

    public SearchController(RankedRetrievalEngine rankedRetrievalEngine,
                            RankedBooleanQueryEngine rankedBooleanQueryEngine,
                            CrawledDocumentRepository crawledDocumentRepository,
                            InvertedIndex invertedIndex,
                            @Qualifier("bm25IdfCalculator") IdfCalculator idfCalculator,
                            Bm25TermScorer termScorer,
                            SpellingCorrectionService spellingCorrectionService,
                            SynonymExpansionService synonymExpansionService,
                            SnippetGeneratorService snippetGeneratorService) {
        this(rankedRetrievalEngine, rankedBooleanQueryEngine, crawledDocumentRepository,
                invertedIndex, idfCalculator, termScorer, spellingCorrectionService,
                synonymExpansionService, snippetGeneratorService, null);
    }

    @Autowired
    public SearchController(RankedRetrievalEngine rankedRetrievalEngine,
                            RankedBooleanQueryEngine rankedBooleanQueryEngine,
                            CrawledDocumentRepository crawledDocumentRepository,
                            InvertedIndex invertedIndex,
                            @Qualifier("bm25IdfCalculator") IdfCalculator idfCalculator,
                            Bm25TermScorer termScorer,
                            @Autowired(required = false) SpellingCorrectionService spellingCorrectionService,
                            @Autowired(required = false) SynonymExpansionService synonymExpansionService,
                            @Autowired(required = false) SnippetGeneratorService snippetGeneratorService,
                            @Autowired(required = false) HybridSearchService hybridSearchService) {
        this.rankedRetrievalEngine = Objects.requireNonNull(rankedRetrievalEngine, "RankedRetrievalEngine cannot be null");
        this.rankedBooleanQueryEngine = Objects.requireNonNull(rankedBooleanQueryEngine, "RankedBooleanQueryEngine cannot be null");
        this.crawledDocumentRepository = Objects.requireNonNull(crawledDocumentRepository, "CrawledDocumentRepository cannot be null");
        this.invertedIndex = Objects.requireNonNull(invertedIndex, "InvertedIndex cannot be null");
        this.idfCalculator = Objects.requireNonNull(idfCalculator, "IdfCalculator cannot be null");
        this.termScorer = Objects.requireNonNull(termScorer, "Bm25TermScorer cannot be null");
        this.spellingCorrectionService = spellingCorrectionService;
        this.synonymExpansionService = synonymExpansionService;
        this.snippetGeneratorService = snippetGeneratorService;
        this.hybridSearchService = hybridSearchService;
        this.assembler = new SearchResponseAssembler(crawledDocumentRepository, invertedIndex, idfCalculator,
                termScorer, synonymExpansionService, snippetGeneratorService);
        this.pipeline = hybridSearchService != null
                ? new HybridResultPipeline(hybridSearchService, crawledDocumentRepository)
                : null;
    }

    /**
     * Backward-compatible Java overload for searches defaulting to lexical retrieval mode.
     */
    public ResponseEntity<?> searchFreeText(String query, int limit, boolean explain) {
        return searchFreeText(query, "lexical", limit, explain);
    }

    /**
     * GET /api/v1/search?q={query}&amp;mode={mode}&amp;limit={limit}&amp;explain={boolean}
     * Executes free-text search across lexical (BM25), dense semantic, or hybrid (RRF) retrieval modes,
     * enriched with spelling suggestions, synonym expansion, and dynamic snippet generation with highlighting.
     */
    public ResponseEntity<?> searchFreeText(String query, String modeStr, int limit, boolean explain) {
        return searchFreeText(query, modeStr, limit, explain, false);
    }

    public ResponseEntity<?> searchFreeText(String query, String modeStr, int limit, boolean explain, boolean rerank) {
        return searchFreeText(query, modeStr, limit, explain, rerank, null, null, false);
    }


    /**
     * With {@code rerank=true}, the top first-stage candidates are rescored by a cross-encoder before truncation.
     */
    @GetMapping
    public ResponseEntity<?> searchFreeText(
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "mode", defaultValue = "lexical") String modeStr,
            @RequestParam(name = "limit", defaultValue = "10") int limit,
            @RequestParam(name = "explain", defaultValue = "false") boolean explain,
            @RequestParam(name = "rerank", defaultValue = "false") boolean rerank,
            @RequestParam(name = "domain", required = false) List<String> domains,
            @RequestParam(name = "maxAgeDays", required = false) Integer maxAgeDays,
            @RequestParam(name = "facets", defaultValue = "false") boolean facets) {

        ResponseEntity<?> validationError = validateQueryParams(query, limit);
        if (validationError != null) {
            return validationError;
        }

        SearchMode searchMode;
        try {
            searchMode = SearchMode.fromString(modeStr);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", ex.getMessage()
            ));
        }

        long startNs = System.nanoTime();
        String trimmedQuery = query.trim();

        // 1. Detect potential spelling errors and suggest didYouMean query
        String didYouMean = null;
        if (spellingCorrectionService != null && !trimmedQuery.contains("\"")) {
            QuerySuggestionResponse suggestion = spellingCorrectionService.suggest(trimmedQuery);
            if (suggestion != null && suggestion.hasCorrection()) {
                didYouMean = suggestion.suggestedQuery();
            }
        }

        // 2. Hybrid pipeline: retrieve, filter/facet, rerank, apply click feedback, cut to the page
        if (pipeline != null) {
            HybridResultPipeline.Outcome outcome = pipeline.run(trimmedQuery, searchMode, limit, rerank,
                    com.searchforge.search.facet.SearchFilters.of(domains, maxAgeDays), facets);
            HybridSearchResult hybridResult = outcome.result();

            long durationMs = (System.nanoTime() - startNs) / 1_000_000;
            RankedSearchResponse response = assembler.hybrid(trimmedQuery, hybridResult, didYouMean, durationMs,
                    explain, assembler.highlightTerms(trimmedQuery, didYouMean), outcome.rerank(), outcome.clickBoosts());
            if (outcome.facets() != null) {
                response = response.withFacets(outcome.facets());
            }
            if (configuredFusionEngine != null && hybridResult.effectiveMode() == SearchMode.HYBRID) {
                response = response.withFusion(configuredFusionEngine.description());
            }
            if (rerank) {
                // Model name when reranking ran, otherwise the reason it was skipped
                var rerankOutcome = outcome.rerank();
                String note = rerankOutcome == null ? "not applied: reranker not configured"
                        : rerankOutcome.applied() ? rerankOutcome.note() : "not applied: " + rerankOutcome.note();
                response = response.withReranker(note);
            }
            return ResponseEntity.ok(response);
        }

        // Fallback for minimal testing harnesses where HybridSearchService is not wired
        if (searchMode != SearchMode.LEXICAL) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Hybrid and semantic search services are not configured in this profile"
            ));
        }

        // 3. Fallback standard BM25 retrieval
        RankedRetrievalEngine.SearchResultPage page = rankedRetrievalEngine.searchPage(trimmedQuery, limit);
        List<RankedSearchResult> rankedResults = page != null ? page.results() : rankedRetrievalEngine.search(trimmedQuery, limit);
        int totalHits = page != null ? page.totalHits() : rankedResults.size();
        long durationMs = (System.nanoTime() - startNs) / 1_000_000;
        Set<String> highlightTerms = assembler.highlightTerms(trimmedQuery, didYouMean);

        return ResponseEntity.ok(assembler.lexical(trimmedQuery, didYouMean, rankedResults, totalHits, durationMs, explain, highlightTerms));
    }

    /**
     * GET /api/v1/search/ranked-boolean?q={booleanQuery}&amp;limit={limit}&amp;explain={boolean}
     * Evaluates a Boolean query AST and ranks matching candidates via BM25 (Mode C).
     */
    @GetMapping("/ranked-boolean")
    public ResponseEntity<?> searchRankedBoolean(
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "limit", defaultValue = "10") int limit,
            @RequestParam(name = "explain", defaultValue = "false") boolean explain) {

        ResponseEntity<?> validationError = validateQueryParams(query, limit);
        if (validationError != null) {
            return validationError;
        }

        try {
            long startNs = System.nanoTime();
            String trimmedQuery = query.trim();
            RankedRetrievalEngine.SearchResultPage page = rankedBooleanQueryEngine.searchRankedBooleanPage(trimmedQuery, limit);
            List<RankedSearchResult> rankedResults = page != null ? page.results() : rankedBooleanQueryEngine.searchRankedBoolean(trimmedQuery, limit);
            int totalHits = page != null ? page.totalHits() : rankedResults.size();
            long durationMs = (System.nanoTime() - startNs) / 1_000_000;

            Set<String> highlightTerms = assembler.highlightTerms(trimmedQuery, null);
            return ResponseEntity.ok(assembler.lexical(trimmedQuery, null, rankedResults, totalHits, durationMs, explain, highlightTerms));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Invalid Boolean query syntax: " + ex.getMessage()
            ));
        }
    }

    /**
     * GET /api/v1/search/filtered?q={query}&amp;filter={booleanFilter}&amp;limit={limit}&amp;explain={boolean}
     * Executes free-text BM25 search restricted strictly to candidate documents passing a Boolean filter (Mode B).
     */
    @GetMapping("/filtered")
    public ResponseEntity<?> searchFiltered(
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "filter", required = false) String filter,
            @RequestParam(name = "limit", defaultValue = "10") int limit,
            @RequestParam(name = "explain", defaultValue = "false") boolean explain) {

        ResponseEntity<?> validationError = validateQueryParams(query, limit);
        if (validationError != null) {
            return validationError;
        }

        if (filter == null || filter.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Filter parameter 'filter' must not be blank"
            ));
        }
        if (filter.length() > MAX_QUERY_LENGTH) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Filter parameter 'filter' must not exceed " + MAX_QUERY_LENGTH + " characters"
            ));
        }

        try {
            long startNs = System.nanoTime();
            String trimmedQuery = query.trim();
            RankedRetrievalEngine.SearchResultPage page = rankedBooleanQueryEngine.searchFilteredPage(trimmedQuery, filter.trim(), limit);
            List<RankedSearchResult> rankedResults = page != null ? page.results() : rankedBooleanQueryEngine.searchFiltered(trimmedQuery, filter.trim(), limit);
            int totalHits = page != null ? page.totalHits() : rankedResults.size();
            long durationMs = (System.nanoTime() - startNs) / 1_000_000;

            Set<String> highlightTerms = assembler.highlightTerms(trimmedQuery, null);
            return ResponseEntity.ok(assembler.lexical(trimmedQuery, null, rankedResults, totalHits, durationMs, explain, highlightTerms));
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Invalid Boolean filter syntax: " + ex.getMessage()
            ));
        }
    }

    private ResponseEntity<?> validateQueryParams(String query, int limit) {
        if (query == null || query.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Search query parameter 'q' must not be blank"
            ));
        }
        if (query.length() > MAX_QUERY_LENGTH) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Search query parameter 'q' must not exceed " + MAX_QUERY_LENGTH + " characters"
            ));
        }
        if (limit < 1 || limit > 100) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Parameter 'limit' must be between 1 and 100"
            ));
        }
        return null;
    }
}
