package com.searchforge.search.fusion;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.util.Locale;
import java.util.Map;

/**
 * How hybrid search combines the BM25 and semantic result lists ({@code search.fusion.*}).
 * Defaults come from the grid search in {@code FusionTuningExperiment}; see docs/evaluation/FUSION_TUNING.md.
 */
@ConfigurationProperties(prefix = "search.fusion")
public class FusionProperties {

    /** "rrf" (reciprocal rank fusion, rank-based) or "convex" (normalized score combination). */
    private String method = "convex";

    /** RRF smoothing constant k: smaller values reward top ranks more strongly. */
    private int rrfConstant = 60;

    /** RRF weight of the BM25 list. */
    private double bm25Weight = 1.0;

    /** RRF weight of the semantic list. */
    private double semanticWeight = 1.0;

    /** Convex combination weight of the semantic list (BM25 gets 1 - alpha). */
    private double alpha = 0.6;

    public boolean isConvex() {
        return method != null && method.trim().toLowerCase(Locale.ROOT).equals("convex");
    }

    public Map<String, Double> rrfWeights() {
        return Map.of("bm25", bm25Weight, "semantic", semanticWeight);
    }

    public String getMethod() { return method; }
    public void setMethod(String method) { this.method = method; }
    public int getRrfConstant() { return rrfConstant; }
    public void setRrfConstant(int rrfConstant) { this.rrfConstant = rrfConstant; }
    public double getBm25Weight() { return bm25Weight; }
    public void setBm25Weight(double bm25Weight) { this.bm25Weight = bm25Weight; }
    public double getSemanticWeight() { return semanticWeight; }
    public void setSemanticWeight(double semanticWeight) { this.semanticWeight = semanticWeight; }
    public double getAlpha() { return alpha; }
    public void setAlpha(double alpha) { this.alpha = alpha; }
}
