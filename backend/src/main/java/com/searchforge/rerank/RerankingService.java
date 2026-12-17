package com.searchforge.rerank;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Two-stage ranking: the first stage (BM25, dense, or hybrid RRF) recalls candidates cheaply; this second stage
 * rescores the top {@code depth} of them with a cross-encoder and reorders them. Candidates below the depth keep
 * their first-stage order after the reranked block. Any failure returns the first-stage ranking unchanged.
 */
public class RerankingService {

    private static final Logger log = LoggerFactory.getLogger(RerankingService.class);

    /**
     * @param result          candidates in final order with ranks renumbered
     * @param rerankScores    cross-encoder score per reranked document
     * @param firstStageRanks rank each document had before reranking
     * @param applied         whether reranking actually ran
     * @param note            why it did not run, or the model name when it did
     */
    public record RerankOutcome(HybridSearchResult result, Map<Long, Double> rerankScores,
                                Map<Long, Integer> firstStageRanks, boolean applied, String note) {}

    private final Reranker reranker;
    private final CrawledDocumentRepository documentRepository;
    private final RerankProperties properties;

    public RerankingService(Reranker reranker, CrawledDocumentRepository documentRepository, RerankProperties properties) {
        this.reranker = reranker;
        this.documentRepository = documentRepository;
        this.properties = properties;
    }

    public int depth() {
        return Math.max(1, properties.getDepth());
    }

    public boolean isAvailable() {
        return properties.isEnabled() && reranker != null && reranker.isAvailable();
    }

    public RerankOutcome rerank(String query, HybridSearchResult firstStage) {
        List<HybridCandidate> candidates = firstStage.candidates();
        if (candidates.isEmpty()) {
            return new RerankOutcome(firstStage, Map.of(), Map.of(), false, "No candidates");
        }
        if (!isAvailable()) {
            return new RerankOutcome(firstStage, Map.of(), Map.of(), false,
                    "Reranker unavailable (model not downloaded or disabled)");
        }

        int depth = Math.min(depth(), candidates.size());
        List<HybridCandidate> head = candidates.subList(0, depth);
        List<HybridCandidate> tail = candidates.subList(depth, candidates.size());

        try {
            long start = System.nanoTime();
            Map<Long, CrawledDocument> documents = documentRepository
                    .findAllById(head.stream().map(HybridCandidate::docId).toList()).stream()
                    .collect(Collectors.toMap(CrawledDocument::getId, Function.identity(), (a, b) -> a));

            List<String> passages = new ArrayList<>(depth);
            for (HybridCandidate candidate : head) {
                passages.add(passage(documents.get(candidate.docId())));
            }
            float[] scores = reranker.score(query, passages);

            Map<Long, Double> rerankScores = new HashMap<>();
            Map<Long, Integer> firstStageRanks = new HashMap<>();
            for (int i = 0; i < head.size(); i++) {
                rerankScores.put(head.get(i).docId(), (double) scores[i]);
            }
            for (HybridCandidate candidate : candidates) {
                firstStageRanks.put(candidate.docId(), candidate.rank());
            }

            List<HybridCandidate> reordered = new ArrayList<>(head);
            reordered.sort(Comparator.comparingDouble((HybridCandidate c) -> rerankScores.get(c.docId())).reversed()
                    .thenComparingInt(HybridCandidate::rank));
            reordered.addAll(tail);

            List<HybridCandidate> renumbered = new ArrayList<>(reordered.size());
            for (int i = 0; i < reordered.size(); i++) {
                HybridCandidate c = reordered.get(i);
                renumbered.add(new HybridCandidate(c.docId(), c.score(), i + 1, c.bm25Score(), c.semanticScore(),
                        c.bm25Rank(), c.semanticRank(), c.rrfScore(), c.matchedTerms(), c.termScores()));
            }

            log.debug("Reranked {} candidates for '{}' in {} ms", depth, query, (System.nanoTime() - start) / 1_000_000);
            HybridSearchResult result = new HybridSearchResult(firstStage.query(), firstStage.requestedMode(),
                    firstStage.effectiveMode(), firstStage.fallback(), firstStage.fallbackReason(), renumbered,
                    firstStage.totalHits());
            return new RerankOutcome(result, rerankScores, firstStageRanks, true, reranker.name());
        } catch (RuntimeException ex) {
            log.warn("Reranking failed for '{}': {}. Returning first-stage ranking.", query, ex.getMessage());
            return new RerankOutcome(firstStage, Map.of(), Map.of(), false, "Reranking failed: " + ex.getMessage());
        }
    }

    private String passage(CrawledDocument doc) {
        if (doc == null) {
            return "";
        }
        String title = doc.getTitle() != null ? doc.getTitle().trim() : "";
        String body = doc.getCleanText() != null ? doc.getCleanText().trim() : "";
        String text = title.isEmpty() ? body : title + ". " + body;
        int limit = Math.max(100, properties.getMaxPassageChars());
        return text.length() <= limit ? text : text.substring(0, limit);
    }
}
