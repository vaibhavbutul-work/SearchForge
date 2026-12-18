package com.searchforge.ranking.controller;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.feedback.ClickFeedbackService;
import com.searchforge.rerank.RerankingService;
import com.searchforge.search.facet.FacetService;
import com.searchforge.search.facet.FacetValue;
import com.searchforge.search.facet.SearchFilters;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;
import com.searchforge.search.hybrid.HybridSearchService;
import com.searchforge.search.hybrid.SearchMode;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * The stages after first-stage hybrid retrieval, in order:
 * site/recency filters and facet counts, then cross-encoder reranking, then click-feedback re-ordering,
 * then the cut to the requested page size. Each stage is optional.
 * Split out of {@link SearchController} so the controller only validates input and orchestrates.
 */
final class HybridResultPipeline {

    /** Filters and facets work over a wider pool so counts reflect more than the visible page. */
    static final int FACET_POOL_SIZE = 200;
    private static final int FEEDBACK_LOOKAHEAD = 10;

    private final HybridSearchService hybridSearchService;
    private final CrawledDocumentRepository documents;
    private final FacetService facetService = new FacetService();
    private RerankingService rerankingService;
    private ClickFeedbackService clickFeedbackService;

    HybridResultPipeline(HybridSearchService hybridSearchService, CrawledDocumentRepository documents) {
        this.hybridSearchService = hybridSearchService;
        this.documents = documents;
    }

    void setRerankingService(RerankingService rerankingService) {
        this.rerankingService = rerankingService;
    }

    void setClickFeedbackService(ClickFeedbackService clickFeedbackService) {
        this.clickFeedbackService = clickFeedbackService;
    }

    /** What the pipeline produced; facets is null unless filters or facets were requested. */
    record Outcome(HybridSearchResult result,
                   Map<String, List<FacetValue>> facets,
                   RerankingService.RerankOutcome rerank,
                   Map<Long, Double> clickBoosts) {
    }

    Outcome run(String query, SearchMode mode, int limit, boolean rerank, SearchFilters filters, boolean facets) {
        boolean rerankRequested = rerank && rerankingService != null;
        boolean feedbackActive = clickFeedbackService != null && clickFeedbackService.hasFeedback(query);
        boolean faceting = filters.isActive() || facets;

        int fetchSize = limit;
        if (rerankRequested) {
            fetchSize = Math.max(fetchSize, rerankingService.depth());
        }
        if (feedbackActive) {
            // Look a little past the page so a clicked result just below the cut can move up
            fetchSize = Math.max(fetchSize, Math.min(limit + FEEDBACK_LOOKAHEAD, 100));
        }
        if (faceting) {
            fetchSize = Math.max(fetchSize, FACET_POOL_SIZE);
        }
        HybridSearchResult result = hybridSearchService.search(query, mode, fetchSize);

        Map<String, List<FacetValue>> facetCounts = null;
        if (faceting) {
            Map<Long, CrawledDocument> poolDocs = documents
                    .findAllById(result.candidates().stream().map(HybridCandidate::docId).toList()).stream()
                    .collect(Collectors.toMap(CrawledDocument::getId, Function.identity(), (a, b) -> a));
            FacetService.FacetedResult faceted = facetService.apply(result, poolDocs, filters, facets, Instant.now());
            result = faceted.result();
            facetCounts = faceted.facets();
        }

        RerankingService.RerankOutcome rerankOutcome = null;
        if (rerankRequested) {
            rerankOutcome = rerankingService.rerank(query, result);
            result = rerankOutcome.result();
        }

        Map<Long, Double> clickBoosts = Map.of();
        if (feedbackActive) {
            ClickFeedbackService.FeedbackOutcome feedback = clickFeedbackService.apply(query, result);
            result = feedback.result();
            clickBoosts = feedback.boosts();
        }

        if (result.candidates().size() > limit) {
            result = new HybridSearchResult(result.query(), result.requestedMode(), result.effectiveMode(),
                    result.fallback(), result.fallbackReason(), result.candidates().subList(0, limit),
                    result.totalHits());
        }
        return new Outcome(result, facetCounts, rerankOutcome, clickBoosts);
    }
}
