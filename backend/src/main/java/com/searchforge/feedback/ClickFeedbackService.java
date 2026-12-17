package com.searchforge.feedback;

import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.context.event.ApplicationReadyEvent;
import org.springframework.context.event.EventListener;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Learns from result clicks and feeds them back into ranking.
 *
 * Clicks are stored durably and aggregated in a {@link ClickModel}. At query time, already-retrieved candidates
 * are re-ordered by {@code 1/log2(rank + 1) + boost}, where the boost grows with position-debiased click evidence
 * for the same query but never exceeds {@code maxBoost}. Documents are only re-ordered, never added, so clicks
 * cannot inject unrelated pages into results.
 */
public class ClickFeedbackService {

    private static final Logger log = LoggerFactory.getLogger(ClickFeedbackService.class);
    private static final int DEDUPE_CAPACITY = 20_000;

    public enum RecordResult { RECORDED, DUPLICATE, DISABLED, UNKNOWN_DOCUMENT, INVALID }

    /** Result after the click boost, plus the boost applied to each document that received one. */
    public record FeedbackOutcome(HybridSearchResult result, Map<Long, Double> boosts) {}

    public record FeedbackStats(boolean enabled, long totalClicks, int queriesWithClicks, Map<String, Integer> topQueries) {}

    private final ClickEventRepository repository;
    private final CrawledDocumentRepository documentRepository;
    private final FeedbackProperties properties;
    private final ClickModel model;
    private final Clock clock;
    private final Map<String, Instant> recentClicks = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Instant> eldest) {
            return size() > DEDUPE_CAPACITY;
        }
    };

    public ClickFeedbackService(ClickEventRepository repository, CrawledDocumentRepository documentRepository,
                                FeedbackProperties properties, Clock clock) {
        this.repository = repository;
        this.documentRepository = documentRepository;
        this.properties = properties;
        this.model = new ClickModel(properties);
        this.clock = clock;
    }

    public boolean isEnabled() {
        return properties.isEnabled();
    }

    /** Rebuilds the in-memory model from recent stored clicks. */
    @EventListener(ApplicationReadyEvent.class)
    public void loadHistory() {
        if (!properties.isEnabled()) {
            return;
        }
        try {
            Instant since = clock.instant().minus(Duration.ofDays(Math.max(1, properties.getLookbackDays())));
            List<ClickEvent> events = repository.findByCreatedAtAfterOrderByCreatedAtAsc(since);
            events.forEach(e -> model.record(e.getQueryKey(), e.getDocId(), e.getPosition(), e.getCreatedAt()));
            if (!events.isEmpty()) {
                log.info("Loaded {} click events into the feedback model ({} queries)", events.size(), model.queryCount());
            }
        } catch (RuntimeException ex) {
            log.warn("Could not load click history: {}", ex.getMessage());
        }
    }

    public RecordResult recordClick(String query, long docId, int position, String clientId) {
        if (!properties.isEnabled()) {
            return RecordResult.DISABLED;
        }
        String queryKey = ClickModel.normalizeQuery(query);
        if (queryKey.isEmpty() || docId <= 0 || position < 1 || position > 1000) {
            return RecordResult.INVALID;
        }
        if (!documentRepository.existsById(docId)) {
            return RecordResult.UNKNOWN_DOCUMENT;
        }

        Instant now = clock.instant();
        String dedupeKey = (clientId == null ? "" : clientId) + '|' + queryKey + '|' + docId;
        synchronized (recentClicks) {
            Instant previous = recentClicks.get(dedupeKey);
            if (previous != null && Duration.between(previous, now).toMinutes() < properties.getDedupeWindowMinutes()) {
                return RecordResult.DUPLICATE;
            }
            recentClicks.put(dedupeKey, now);
        }

        repository.save(new ClickEvent(queryKey, docId, position, now));
        model.record(queryKey, docId, position, now);
        return RecordResult.RECORDED;
    }

    /** True when there are clicks for this query, i.e. when {@link #apply} could change the order. */
    public boolean hasFeedback(String query) {
        return properties.isEnabled() && model.hasEvidence(ClickModel.normalizeQuery(query));
    }

    public FeedbackOutcome apply(String query, HybridSearchResult result) {
        if (!properties.isEnabled() || result.candidates().isEmpty()) {
            return new FeedbackOutcome(result, Map.of());
        }
        Map<Long, Double> evidence = model.evidence(ClickModel.normalizeQuery(query), clock.instant());
        if (evidence.isEmpty()) {
            return new FeedbackOutcome(result, Map.of());
        }

        List<HybridCandidate> candidates = result.candidates();
        Map<Long, Double> boosts = new HashMap<>();
        Map<Long, Double> combined = new HashMap<>();
        for (HybridCandidate c : candidates) {
            double boost = model.boost(evidence.getOrDefault(c.docId(), 0.0));
            if (boost > 0) {
                boosts.put(c.docId(), Math.round(boost * 10_000.0) / 10_000.0);
            }
            combined.put(c.docId(), 1.0 / (Math.log(c.rank() + 1) / Math.log(2)) + boost);
        }
        if (boosts.isEmpty()) {
            return new FeedbackOutcome(result, Map.of());
        }

        List<HybridCandidate> reordered = new ArrayList<>(candidates);
        reordered.sort(Comparator.comparingDouble((HybridCandidate c) -> combined.get(c.docId())).reversed()
                .thenComparingInt(HybridCandidate::rank));
        List<HybridCandidate> renumbered = new ArrayList<>(reordered.size());
        for (int i = 0; i < reordered.size(); i++) {
            HybridCandidate c = reordered.get(i);
            renumbered.add(new HybridCandidate(c.docId(), c.score(), i + 1, c.bm25Score(), c.semanticScore(),
                    c.bm25Rank(), c.semanticRank(), c.rrfScore(), c.matchedTerms(), c.termScores()));
        }
        HybridSearchResult boosted = new HybridSearchResult(result.query(), result.requestedMode(), result.effectiveMode(),
                result.fallback(), result.fallbackReason(), renumbered, result.totalHits());
        return new FeedbackOutcome(boosted, boosts);
    }

    public FeedbackStats stats() {
        return new FeedbackStats(properties.isEnabled(), model.totalClicks(), model.queryCount(), model.topQueries(10));
    }

    ClickModel model() {
        return model;
    }
}
