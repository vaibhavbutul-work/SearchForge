package com.searchforge.ranking.evaluation;

import com.searchforge.search.fusion.ConvexCombinationFusionEngine;
import com.searchforge.search.fusion.RankFusionEngine;
import com.searchforge.search.fusion.ReciprocalRankFusionEngine;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchService;
import com.searchforge.search.hybrid.SearchMode;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Grid search over hybrid fusion functions with a proper held-out check.
 *
 * Every configuration is scored on the DEV + TUNING splits (36 queries). The best RRF and best convex
 * configurations are then evaluated once on the untouched EVAL split (12 queries), next to the RRF k=60
 * baseline, so the reported improvement is not the result of tuning on the test queries.
 */
public class FusionTuningExperiment {

    public record Config(String method, int rrfK, double semanticWeight, double alpha) {
        public String label() {
            return method.equals("rrf")
                    ? String.format(Locale.ROOT, "RRF k=%d, w_sem=%.2f", rrfK, semanticWeight)
                    : String.format(Locale.ROOT, "Convex alpha=%.2f", alpha);
        }

        RankFusionEngine engine() {
            return method.equals("rrf") ? new ReciprocalRankFusionEngine(rrfK) : new ConvexCombinationFusionEngine(alpha);
        }

        Map<String, Double> weights() {
            return method.equals("rrf") ? Map.of("bm25", 1.0, "semantic", semanticWeight) : Map.of();
        }
    }

    public record Score(Config config, double ndcg10, double ndcg5, double mrr) {}

    public record Report(List<Score> grid, Score baselineEval, Score bestRrfEval, Score bestConvexEval,
                         Config bestRrf, Config bestConvex, boolean neural) {}

    public static final Config BASELINE = new Config("rrf", 60, 1.0, 0);

    private final HybridRelevanceEvaluator evaluator;

    public FusionTuningExperiment(HybridRelevanceEvaluator evaluator) {
        this.evaluator = evaluator;
    }

    public static List<Config> grid() {
        List<Config> configs = new ArrayList<>();
        for (int k : new int[]{1, 5, 10, 20, 40, 60, 100}) {
            for (double w : new double[]{0.5, 0.75, 1.0, 1.25, 1.5, 2.0}) {
                configs.add(new Config("rrf", k, w, 0));
            }
        }
        for (int i = 0; i <= 20; i++) {
            configs.add(new Config("convex", 0, 1.0, i / 20.0));
        }
        return configs;
    }

    public Report run() {
        List<EvaluationQueryV2> tuning = new ArrayList<>(SearchForgeEvaluationDataset.getQueriesBySplit(EvaluationDatasetSplit.DEV));
        tuning.addAll(SearchForgeEvaluationDataset.getQueriesBySplit(EvaluationDatasetSplit.TUNING));
        List<EvaluationQueryV2> holdout = SearchForgeEvaluationDataset.getQueriesBySplit(EvaluationDatasetSplit.EVAL);

        List<Score> scores = new ArrayList<>();
        for (Config config : grid()) {
            scores.add(score(config, tuning));
        }
        Comparator<Score> byQuality = Comparator.comparingDouble(Score::ndcg10)
                .thenComparingDouble(Score::mrr).thenComparingDouble(Score::ndcg5);
        Config bestRrf = scores.stream().filter(s -> s.config().method().equals("rrf")).max(byQuality).orElseThrow().config();
        Config bestConvex = scores.stream().filter(s -> s.config().method().equals("convex")).max(byQuality).orElseThrow().config();

        boolean neural = !(evaluator.getEmbeddingModel() instanceof com.searchforge.semantic.embedding.DeterministicEmbeddingModel);
        return new Report(scores, score(BASELINE, holdout), score(bestRrf, holdout), score(bestConvex, holdout),
                bestRrf, bestConvex, neural);
    }

    public Score score(Config config, List<EvaluationQueryV2> queries) {
        HybridSearchService service = evaluator.hybridWith(config.engine(), config.weights());
        List<EvaluationMetricsAggregator.QueryEvaluationMetrics> metrics = new ArrayList<>();
        for (EvaluationQueryV2 query : queries) {
            List<Long> ids = service.search(query.queryText(), SearchMode.HYBRID, 10).candidates().stream()
                    .map(HybridCandidate::docId).toList();
            metrics.add(EvaluationMetricsAggregator.evaluateQuery(ids, query));
        }
        EvaluationMetricsAggregator.AggregateMetricsSummary s = EvaluationMetricsAggregator.aggregate(metrics);
        return new Score(config, s.meanNdcgAt10(), s.meanNdcgAt5(), s.mrr());
    }
}
