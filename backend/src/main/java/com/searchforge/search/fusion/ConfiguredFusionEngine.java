package com.searchforge.search.fusion;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

/**
 * The fusion engine hybrid search uses, chosen and tuned by {@link FusionProperties}. Callers that pass no
 * per-source weights get the configured ones.
 */
@Component
@Primary
public class ConfiguredFusionEngine implements RankFusionEngine {

    private static final Logger log = LoggerFactory.getLogger(ConfiguredFusionEngine.class);

    private final RankFusionEngine delegate;
    private final Map<String, Double> defaultWeights;
    private final String description;

    public ConfiguredFusionEngine(FusionProperties properties) {
        if (properties.isConvex()) {
            this.delegate = new ConvexCombinationFusionEngine(properties.getAlpha());
            this.defaultWeights = Map.of();
            this.description = String.format("convex(alpha=%.2f)", properties.getAlpha());
        } else {
            this.delegate = new ReciprocalRankFusionEngine(properties.getRrfConstant());
            this.defaultWeights = properties.rrfWeights();
            this.description = String.format("rrf(k=%d, w_bm25=%.2f, w_semantic=%.2f)", properties.getRrfConstant(),
                    properties.getBm25Weight(), properties.getSemanticWeight());
        }
        log.info("Hybrid fusion: {}", description);
    }

    public String description() {
        return description;
    }

    @Override
    public List<FusedDocumentResult> fuse(Map<String, List<RankedItem>> rankedLists, Map<String, Double> sourceWeights, int topK) {
        Map<String, Double> weights = sourceWeights == null || sourceWeights.isEmpty() ? defaultWeights : sourceWeights;
        return delegate.fuse(rankedLists, weights, topK);
    }
}
