package com.searchforge.feedback;

import java.text.Normalizer;
import java.time.Duration;
import java.time.Instant;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * In-memory, position-debiased click statistics per (query, document).
 *
 * Users click top results partly just because they are on top. Following unbiased learning-to-rank
 * (Joachims et al., 2017), each click is weighted by the inverse of the probability that its position was
 * examined, modelled as (1/rank)^eta, so a click at rank 5 counts five times a click at rank 1 (eta = 1).
 * Evidence decays exponentially with a configurable half-life so stale preferences fade.
 */
public class ClickModel {

    private static final int MAX_QUERIES = 50_000;

    /** Decayed weight plus the time it was last brought up to date. */
    private static final class Evidence {
        double weight;
        Instant asOf;
        int clicks;
    }

    private final FeedbackProperties properties;
    private final Map<String, Map<Long, Evidence>> byQuery = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Map<Long, Evidence>> eldest) {
            return size() > MAX_QUERIES;
        }
    };
    private long totalClicks;

    public ClickModel(FeedbackProperties properties) {
        this.properties = properties;
    }

    /** Lowercases, strips accents and punctuation, and collapses whitespace so equivalent queries share stats. */
    public static String normalizeQuery(String query) {
        if (query == null) {
            return "";
        }
        String text = Normalizer.normalize(query, Normalizer.Form.NFKD).replaceAll("\\p{M}", "");
        text = text.toLowerCase(Locale.ROOT).replaceAll("[^\\p{L}\\p{N}]+", " ").trim();
        return text.length() > 512 ? text.substring(0, 512) : text;
    }

    /** Inverse-propensity weight of one click at the given 1-based rank. */
    public double clickWeight(int position) {
        int rank = Math.max(1, position);
        double weight = Math.pow(rank, properties.getPropensityExponent());
        return Math.min(weight, Math.max(1.0, properties.getMaxClickWeight()));
    }

    public synchronized void record(String queryKey, long docId, int position, Instant at) {
        if (queryKey == null || queryKey.isBlank()) {
            return;
        }
        Evidence evidence = byQuery.computeIfAbsent(queryKey, k -> new HashMap<>())
                .computeIfAbsent(docId, k -> new Evidence());
        if (evidence.asOf == null) {
            evidence.asOf = at;
        }
        if (at.isAfter(evidence.asOf)) {
            evidence.weight *= decay(evidence.asOf, at);
            evidence.asOf = at;
            evidence.weight += clickWeight(position);
        } else {
            // Out-of-order (e.g. replay): decay the new click back to the evidence's timestamp
            evidence.weight += clickWeight(position) * decay(at, evidence.asOf);
        }
        evidence.clicks++;
        totalClicks++;
    }

    /** Decayed debiased click weight per document for a normalized query, as of {@code now}. */
    public synchronized Map<Long, Double> evidence(String queryKey, Instant now) {
        Map<Long, Evidence> docs = byQuery.get(queryKey);
        if (docs == null || docs.isEmpty()) {
            return Map.of();
        }
        Map<Long, Double> result = new HashMap<>();
        docs.forEach((docId, e) -> {
            double w = e.weight * decay(e.asOf, now);
            if (w > 1e-6) {
                result.put(docId, w);
            }
        });
        return Collections.unmodifiableMap(result);
    }

    public synchronized boolean hasEvidence(String queryKey) {
        Map<Long, Evidence> docs = byQuery.get(queryKey);
        return docs != null && !docs.isEmpty();
    }

    /** Confidence-scaled boost in [0, maxBoost): w / (w + m) * maxBoost. */
    public double boost(double weight) {
        if (weight <= 0) {
            return 0.0;
        }
        double confidence = weight / (weight + Math.max(1e-9, properties.getPriorStrength()));
        return properties.getMaxBoost() * confidence;
    }

    public synchronized int queryCount() {
        return byQuery.size();
    }

    public synchronized long totalClicks() {
        return totalClicks;
    }

    /** Raw (undecayed) click counts for the most-clicked queries, for the stats endpoint. */
    public synchronized Map<String, Integer> topQueries(int limit) {
        Map<String, Integer> counts = new HashMap<>();
        byQuery.forEach((q, docs) -> counts.put(q, docs.values().stream().mapToInt(e -> e.clicks).sum()));
        Map<String, Integer> top = new LinkedHashMap<>();
        counts.entrySet().stream()
                .sorted(Map.Entry.<String, Integer>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(limit)
                .forEach(e -> top.put(e.getKey(), e.getValue()));
        return top;
    }

    private double decay(Instant from, Instant to) {
        double halfLifeDays = properties.getHalfLifeDays();
        if (halfLifeDays <= 0 || !to.isAfter(from)) {
            return 1.0;
        }
        double days = Duration.between(from, to).toMillis() / 86_400_000.0;
        return Math.pow(0.5, days / halfLifeDays);
    }
}
