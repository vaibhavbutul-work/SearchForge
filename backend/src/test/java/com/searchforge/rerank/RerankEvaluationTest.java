package com.searchforge.rerank;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.ranking.evaluation.EvaluationMetricsAggregator;
import com.searchforge.ranking.evaluation.EvaluationQueryV2;
import com.searchforge.ranking.evaluation.HybridRelevanceEvaluator;
import com.searchforge.ranking.evaluation.SearchForgeEvaluationCorpus;
import com.searchforge.ranking.evaluation.SearchForgeEvaluationDataset;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchService;
import com.searchforge.search.hybrid.SearchMode;
import com.searchforge.semantic.embedding.DeterministicEmbeddingModel;
import com.searchforge.semantic.tokenizer.WordPieceTokenizer;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

import java.io.File;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Measures cross-encoder reranking on the 48-query graded relevance benchmark: each first-stage mode is
 * compared with and without reranking its top-20 candidates.
 */
@Tag("evaluation")
@DisplayName("Cross-Encoder Reranking Quality Evaluation (48 queries)")
class RerankEvaluationTest {

    private static final int DEPTH = 20;

    @Test
    void rerankingImprovesOrDoesNotHurtRanking() throws Exception {
        RerankProperties properties = new RerankProperties();
        String modelPath = properties.resolveModelPath();
        assumeTrue(!modelPath.isBlank() && new File(modelPath).isFile(), "Cross-encoder model not downloaded");

        HybridRelevanceEvaluator evaluator = new HybridRelevanceEvaluator();
        boolean neural = !(evaluator.getEmbeddingModel() instanceof DeterministicEmbeddingModel);
        HybridSearchService search = evaluator.getHybridSearchService();
        List<EvaluationQueryV2> queries = SearchForgeEvaluationDataset.getAllQueries();

        Map<String, List<EvaluationMetricsAggregator.QueryEvaluationMetrics>> metrics = new LinkedHashMap<>();
        long rerankNanos = 0;

        try (OnnxCrossEncoderReranker reranker =
                     new OnnxCrossEncoderReranker(properties, new WordPieceTokenizer("classpath:models/vocab.txt"))) {
            for (SearchMode mode : List.of(SearchMode.LEXICAL, SearchMode.SEMANTIC, SearchMode.HYBRID)) {
                String base = mode.name().toLowerCase(Locale.ROOT);
                for (EvaluationQueryV2 query : queries) {
                    List<Long> firstStage = search.search(query.queryText(), mode, DEPTH).candidates().stream()
                            .map(HybridCandidate::docId).toList();
                    metrics.computeIfAbsent(base, k -> new ArrayList<>())
                            .add(EvaluationMetricsAggregator.evaluateQuery(firstStage.subList(0, Math.min(10, firstStage.size())), query));

                    long start = System.nanoTime();
                    List<Long> reranked = rerank(reranker, query.queryText(), firstStage);
                    rerankNanos += System.nanoTime() - start;
                    metrics.computeIfAbsent(base + " + rerank", k -> new ArrayList<>())
                            .add(EvaluationMetricsAggregator.evaluateQuery(reranked.subList(0, Math.min(10, reranked.size())), query));
                }
            }
        }

        StringBuilder table = new StringBuilder("\n=== RERANK EVALUATION (embeddings: " + (neural ? "ONNX" : "deterministic") + ") ===\n");
        table.append("| Pipeline | NDCG@5 | NDCG@10 | MRR | P@5 |\n|---|---:|---:|---:|---:|\n");
        Map<String, EvaluationMetricsAggregator.AggregateMetricsSummary> summaries = new LinkedHashMap<>();
        metrics.forEach((name, list) -> {
            EvaluationMetricsAggregator.AggregateMetricsSummary s = EvaluationMetricsAggregator.aggregate(list);
            summaries.put(name, s);
            table.append(String.format(Locale.ROOT, "| %s | %.3f | %.3f | %.3f | %.3f |%n",
                    name, s.meanNdcgAt5(), s.meanNdcgAt10(), s.mrr(), s.meanPrecisionAt5()));
        });
        table.append(String.format(Locale.ROOT, "Mean rerank latency (top-%d): %.1f ms/query%n",
                DEPTH, rerankNanos / 1e6 / (queries.size() * 3)));
        System.out.println(table);

        // Reranking BM25 must not degrade it: the cross-encoder is a strictly stronger relevance model
        assertTrue(summaries.get("lexical + rerank").meanNdcgAt10() >= summaries.get("lexical").meanNdcgAt10() - 0.01,
                "Reranking degraded BM25 NDCG@10");
    }

    private static List<Long> rerank(OnnxCrossEncoderReranker reranker, String query, List<Long> ids) {
        if (ids.isEmpty()) {
            return ids;
        }
        List<String> passages = ids.stream().map(id -> {
            CrawledDocument doc = SearchForgeEvaluationCorpus.getDocument(id).orElseThrow();
            return doc.getTitle() + ". " + doc.getCleanText();
        }).toList();
        float[] scores = reranker.score(query, passages);
        return IntStream.range(0, ids.size()).boxed()
                .sorted(Comparator.comparingDouble((Integer i) -> -scores[i]).thenComparingInt(i -> i))
                .map(ids::get)
                .toList();
    }
}
