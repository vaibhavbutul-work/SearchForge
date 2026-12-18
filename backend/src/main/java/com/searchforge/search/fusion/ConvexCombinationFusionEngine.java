package com.searchforge.search.fusion;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Score-based hybrid fusion by convex combination (Bruch, Gai and Ingber, "An Analysis of Fusion Functions for
 * Hybrid Retrieval", ACM TOIS 2023):
 *
 * <pre>
 *   fused(d) = alpha * norm_semantic(d) + (1 - alpha) * norm_bm25(d)
 * </pre>
 *
 * Unlike RRF, which only looks at ranks, this uses how much better one result scored than the next. Each list
 * is min-max normalized to [0, 1] within the query, and a document missing from a list scores 0 there.
 * With more than two sources, {@code alpha} is ignored and the per-source weights are normalized to sum to 1.
 */
public class ConvexCombinationFusionEngine implements RankFusionEngine {

    public static final String SEMANTIC = "semantic";

    private final double alpha;

    public ConvexCombinationFusionEngine(double alpha) {
        if (alpha < 0 || alpha > 1 || Double.isNaN(alpha)) {
            throw new IllegalArgumentException("alpha must be in [0, 1], got: " + alpha);
        }
        this.alpha = alpha;
    }

    public double getAlpha() {
        return alpha;
    }

    @Override
    public List<FusedDocumentResult> fuse(Map<String, List<RankedItem>> rankedLists, Map<String, Double> sourceWeights, int topK) {
        if (topK <= 0) {
            throw new IllegalArgumentException("topK must be positive, got: " + topK);
        }
        if (rankedLists == null || rankedLists.isEmpty()) {
            return Collections.emptyList();
        }

        Map<String, Double> weights = weights(rankedLists.keySet(), sourceWeights);
        Map<Long, Map<String, Double>> contributions = new HashMap<>();
        Map<Long, Map<String, Integer>> ranks = new HashMap<>();
        Map<Long, Map<String, Double>> rawScores = new HashMap<>();

        for (Map.Entry<String, List<RankedItem>> entry : rankedLists.entrySet()) {
            String source = entry.getKey() != null ? entry.getKey() : "unknown";
            List<RankedItem> items = entry.getValue();
            if (items == null || items.isEmpty()) {
                continue;
            }
            double min = Double.POSITIVE_INFINITY;
            double max = Double.NEGATIVE_INFINITY;
            for (RankedItem item : items) {
                if (item != null) {
                    min = Math.min(min, item.originalScore());
                    max = Math.max(max, item.originalScore());
                }
            }
            double range = max - min;
            double weight = weights.getOrDefault(source, 0.0);
            Set<Long> seen = new HashSet<>();
            for (RankedItem item : items) {
                if (item == null || !seen.add(item.documentId())) {
                    continue;
                }
                // A single-element or constant list gets full credit: it carries no spread to normalize
                double normalized = range > 1e-12 ? (item.originalScore() - min) / range : 1.0;
                long id = item.documentId();
                contributions.computeIfAbsent(id, k -> new LinkedHashMap<>()).put(source, weight * normalized);
                ranks.computeIfAbsent(id, k -> new LinkedHashMap<>()).put(source, item.rank());
                rawScores.computeIfAbsent(id, k -> new LinkedHashMap<>()).put(source, item.originalScore());
            }
        }

        List<FusedDocumentResult> fused = new ArrayList<>(contributions.size());
        contributions.forEach((id, parts) -> fused.add(new FusedDocumentResult(id,
                parts.values().stream().mapToDouble(Double::doubleValue).sum(), 0,
                ranks.get(id), rawScores.get(id), parts)));
        fused.sort(FusedDocumentResult.COMPARATOR);

        int count = Math.min(fused.size(), topK);
        List<FusedDocumentResult> result = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            result.add(fused.get(i).withFinalRank(i + 1));
        }
        return Collections.unmodifiableList(result);
    }

    private Map<String, Double> weights(Set<String> sources, Map<String, Double> sourceWeights) {
        Map<String, Double> weights = new HashMap<>();
        if (sources.size() == 2 && sources.contains(SEMANTIC)) {
            for (String source : sources) {
                weights.put(source, source.equals(SEMANTIC) ? alpha : 1.0 - alpha);
            }
            return weights;
        }
        double total = 0;
        for (String source : sources) {
            double w = sourceWeights != null ? sourceWeights.getOrDefault(source, 1.0) : 1.0;
            weights.put(source, Math.max(0, w));
            total += Math.max(0, w);
        }
        double sum = total > 0 ? total : 1;
        weights.replaceAll((k, v) -> v / sum);
        return weights;
    }
}
