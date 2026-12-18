package com.searchforge.ranking.evaluation;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.util.Comparator;
import java.util.Locale;

import static org.junit.jupiter.api.Assertions.*;

@Tag("evaluation")
@DisplayName("Hybrid fusion grid search with held-out EVAL check")
class FusionTuningExperimentTest {

    @Test
    void gridSearchAndHoldout() {
        FusionTuningExperiment.Report report = new FusionTuningExperiment(new HybridRelevanceEvaluator()).run();
        assertEquals(FusionTuningExperiment.grid().size(), report.grid().size());

        StringBuilder out = new StringBuilder("\n=== FUSION TUNING (embeddings: " + (report.neural() ? "ONNX" : "deterministic") + ") ===\n");
        out.append("Top 8 on DEV+TUNING (36 queries):\n");
        report.grid().stream().sorted(Comparator.comparingDouble(FusionTuningExperiment.Score::ndcg10).reversed()
                        .thenComparing(Comparator.comparingDouble(FusionTuningExperiment.Score::mrr).reversed()))
                .limit(8).forEach(s -> out.append(line(s)));
        out.append("Convex alpha sweep:\n");
        report.grid().stream().filter(s -> s.config().method().equals("convex")).forEach(s -> out.append(line(s)));
        out.append("Held-out EVAL (12 queries):\n");
        out.append("  baseline    ").append(line(report.baselineEval()));
        out.append("  best RRF    ").append(line(report.bestRrfEval()));
        out.append("  best convex ").append(line(report.bestConvexEval()));
        System.out.println(out);

        assertTrue(report.bestRrfEval().ndcg10() > 0.5);
    }

    private static String line(FusionTuningExperiment.Score s) {
        return String.format(Locale.ROOT, "%-22s NDCG@10=%.4f NDCG@5=%.4f MRR=%.4f%n",
                s.config().label(), s.ndcg10(), s.ndcg5(), s.mrr());
    }
}
