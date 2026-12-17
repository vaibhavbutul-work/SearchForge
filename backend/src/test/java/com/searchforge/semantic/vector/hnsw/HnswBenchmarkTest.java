package com.searchforge.semantic.vector.hnsw;

import com.searchforge.semantic.vector.ExactVectorSimilarityEngine;
import com.searchforge.semantic.vector.InMemoryVectorStorage;
import com.searchforge.semantic.vector.VectorSearchResult;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Exact vs HNSW benchmark at production dimensionality (384-D, all-MiniLM-L6-v2).
 * Opt-in because it takes ~1 minute: {@code ./mvnw test -Dtest=HnswBenchmarkTest -Dhnsw.benchmark=true}.
 * Prints a Markdown table used in docs/evaluation/HNSW_EVALUATION.md.
 */
@DisplayName("HNSW vs Exact Benchmark (opt-in)")
class HnswBenchmarkTest {

    @Test
    void benchmark() {
        assumeTrue(Boolean.getBoolean("hnsw.benchmark"), "Set -Dhnsw.benchmark=true to run");
        int dim = 384;
        int queries = 300;
        int k = 10;
        StringBuilder out = new StringBuilder();
        out.append("| Dataset | Vectors | Build (s) | ef | Recall@10 | Exact p50 (ms) | HNSW p50 (ms) | Speedup |\n");
        out.append("|---|---:|---:|---:|---:|---:|---:|---:|\n");

        for (String dataset : new String[]{"manifold-24d", "isotropic-clusters"}) {
        for (int n : new int[]{10_000, 50_000}) {
            boolean manifold = dataset.startsWith("manifold");
            float[][] data = manifold ? manifoldVectors(n, dim, 24, 1L) : HnswIndexTest.clusteredVectors(n, dim, 100, 1L);
            float[][] qs = manifold ? manifoldVectors(queries, dim, 24, 2L) : HnswIndexTest.clusteredVectors(queries, dim, 100, 2L);

            InMemoryVectorStorage storage = new InMemoryVectorStorage(dim);
            for (int i = 0; i < n; i++) storage.put(i + 1, data[i]);
            ExactVectorSimilarityEngine exact = new ExactVectorSimilarityEngine(storage);

            long buildStart = System.nanoTime();
            HnswIndex index = new HnswIndex(dim, 16, 200, 42L);
            for (int i = 0; i < n; i++) index.add(i + 1, data[i]);
            double buildSeconds = (System.nanoTime() - buildStart) / 1e9;

            // warmup
            for (int i = 0; i < 50; i++) {
                exact.search(qs[i], k);
                index.search(qs[i], k, 64, null);
            }

            double[] exactTimes = new double[queries];
            List<Set<Long>> truth = new java.util.ArrayList<>();
            for (int i = 0; i < queries; i++) {
                long t = System.nanoTime();
                List<VectorSearchResult> r = exact.search(qs[i], k);
                exactTimes[i] = (System.nanoTime() - t) / 1e6;
                Set<Long> ids = new HashSet<>();
                r.forEach(x -> ids.add(x.documentId()));
                truth.add(ids);
            }
            double exactP50 = median(exactTimes);

            for (int ef : new int[]{16, 32, 64, 128, 256}) {
                double[] times = new double[queries];
                int hits = 0;
                for (int i = 0; i < queries; i++) {
                    long t = System.nanoTime();
                    List<HnswIndex.Neighbor> r = index.search(qs[i], k, ef, null);
                    times[i] = (System.nanoTime() - t) / 1e6;
                    for (HnswIndex.Neighbor nb : r) if (truth.get(i).contains(nb.documentId())) hits++;
                }
                double p50 = median(times);
                out.append(String.format(Locale.ROOT, "| %s | %,d | %.1f | %d | %.3f | %.2f | %.3f | %.0fx |%n",
                        dataset, n, buildSeconds, ef, hits / (double) (queries * k), exactP50, p50, exactP50 / p50));
            }
        }
        }
        System.out.println("\n=== HNSW BENCHMARK ===\n" + out);
    }

    /**
     * Vectors with low intrinsic dimensionality: a latent Gaussian in {@code latentDim} dimensions with
     * cluster structure, linearly projected to {@code dim} dimensions plus small isotropic noise. This mimics
     * sentence embeddings, which occupy a low-dimensional subspace of their ambient space.
     */
    static float[][] manifoldVectors(int n, int dim, int latentDim, long seed) {
        java.util.Random projectionRandom = new java.util.Random(12345L); // shared projection for data and queries
        float[][] projection = new float[latentDim][dim];
        for (float[] row : projection) for (int d = 0; d < dim; d++) row[d] = (float) projectionRandom.nextGaussian();
        float[][] centers = new float[200][latentDim];
        for (float[] c : centers) for (int d = 0; d < latentDim; d++) c[d] = (float) projectionRandom.nextGaussian() * 2f;

        java.util.Random random = new java.util.Random(seed);
        float[][] out = new float[n][];
        for (int i = 0; i < n; i++) {
            float[] center = centers[random.nextInt(centers.length)];
            float[] latent = new float[latentDim];
            for (int d = 0; d < latentDim; d++) latent[d] = center[d] + (float) random.nextGaussian();
            float[] v = new float[dim];
            for (int l = 0; l < latentDim; l++) for (int d = 0; d < dim; d++) v[d] += latent[l] * projection[l][d];
            for (int d = 0; d < dim; d++) v[d] += 0.5f * (float) random.nextGaussian();
            out[i] = com.searchforge.semantic.vector.VectorMath.normalize(v);
        }
        return out;
    }

    private static double median(double[] values) {
        double[] copy = values.clone();
        java.util.Arrays.sort(copy);
        return copy[copy.length / 2];
    }
}
