package com.searchforge.semantic.vector.hnsw;

import com.searchforge.semantic.vector.VectorMath;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("HNSW Index Correctness and Recall Tests")
class HnswIndexTest {

    private static final int DIM = 64;
    private static final int N = 3000;
    private static float[][] vectors;
    private static HnswIndex index;

    /** Clustered unit vectors: realistic for text embeddings, harder than uniform noise for greedy search. */
    static float[][] clusteredVectors(int n, int dim, int clusters, long seed) {
        Random random = new Random(seed);
        float[][] centers = new float[clusters][dim];
        for (float[] center : centers) {
            for (int d = 0; d < dim; d++) center[d] = (float) random.nextGaussian();
        }
        float[][] result = new float[n][];
        for (int i = 0; i < n; i++) {
            float[] center = centers[random.nextInt(clusters)];
            float[] v = new float[dim];
            for (int d = 0; d < dim; d++) v[d] = center[d] + 0.35f * (float) random.nextGaussian();
            result[i] = VectorMath.normalize(v);
        }
        return result;
    }

    static List<Long> bruteForce(float[][] data, float[] query, int k, Set<Long> excluded) {
        return IntStream.range(0, data.length)
                .filter(i -> !excluded.contains((long) i + 1))
                .boxed()
                .sorted(Comparator.comparingDouble(i -> -dot(data[i], query)))
                .limit(k)
                .map(i -> (long) i + 1)
                .toList();
    }

    static double dot(float[] a, float[] b) {
        double s = 0;
        for (int i = 0; i < a.length; i++) s += a[i] * b[i];
        return s;
    }

    @BeforeAll
    static void build() {
        vectors = clusteredVectors(N, DIM, 25, 7L);
        index = new HnswIndex(DIM, 16, 200, 42L);
        for (int i = 0; i < N; i++) {
            index.add(i + 1, vectors[i]);
        }
    }

    @Test
    @DisplayName("Recall@10 against exact brute-force search is at least 0.95")
    void recallAtTen() {
        float[][] queries = clusteredVectors(200, DIM, 25, 99L);
        int k = 10;
        int hits = 0;
        for (float[] query : queries) {
            Set<Long> truth = new HashSet<>(bruteForce(vectors, query, k, Set.of()));
            for (HnswIndex.Neighbor neighbor : index.search(query, k, 100, null)) {
                if (truth.contains(neighbor.documentId())) hits++;
            }
        }
        double recall = hits / (double) (queries.length * k);
        assertTrue(recall >= 0.95, "Recall@10 too low: " + recall);
    }

    @Test
    @DisplayName("Results are sorted by descending similarity and similarities match the true dot product")
    void sortedAndExactScores() {
        float[] query = vectors[123];
        List<HnswIndex.Neighbor> results = index.search(query, 10, 100, null);
        assertEquals(10, results.size());
        assertEquals(124L, results.get(0).documentId(), "A stored vector must find itself first");
        for (int i = 1; i < results.size(); i++) {
            assertTrue(results.get(i - 1).similarity() >= results.get(i).similarity());
        }
        HnswIndex.Neighbor top = results.get(0);
        assertEquals(dot(vectors[123], query), top.similarity(), 1e-4);
    }

    @Test
    @DisplayName("Builds a multi-layer hierarchy")
    void buildsLayers() {
        assertTrue(index.maxLevel() >= 1, "3000 nodes with M=16 should produce at least two layers");
        assertEquals(N, index.size());
    }

    @Test
    @DisplayName("Deleted documents are never returned, and updates replace the old vector")
    void deletesAndUpdates() {
        float[][] data = clusteredVectors(500, DIM, 10, 3L);
        HnswIndex small = new HnswIndex(DIM, 8, 64, 1L);
        for (int i = 0; i < data.length; i++) small.add(i + 1, data[i]);

        Set<Long> removed = new HashSet<>();
        for (long id = 1; id <= 100; id++) {
            assertTrue(small.remove(id));
            removed.add(id);
        }
        assertFalse(small.remove(1L), "Removing twice must report false");
        assertEquals(400, small.size());

        for (int q = 0; q < 50; q++) {
            for (HnswIndex.Neighbor n : small.search(data[q], 10, 64, null)) {
                assertFalse(removed.contains(n.documentId()), "Tombstoned document returned: " + n.documentId());
            }
        }

        // Update document 200 to point exactly at a new direction and find it there
        float[] target = data[450].clone();
        small.add(200, target);
        assertEquals(200L, small.search(target, 2, 64, null).stream()
                .filter(n -> n.documentId() == 200L).findFirst().orElseThrow().documentId());
        assertEquals(400, small.size(), "Update must not change the live count");
    }

    @Test
    @DisplayName("Filters are applied and the beam widens to still return k results")
    void filterWidensBeam() {
        List<HnswIndex.Neighbor> evens = index.search(vectors[10], 10, 20, id -> id % 2 == 0);
        assertEquals(10, evens.size());
        evens.forEach(n -> assertEquals(0, n.documentId() % 2));
    }

    @Test
    @DisplayName("Empty index and invalid input are handled")
    void edgeCases() {
        HnswIndex empty = new HnswIndex(4, 4, 8, 0L);
        assertTrue(empty.search(new float[]{1, 0, 0, 0}, 5, 10, null).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> empty.add(1, new float[3]));
        assertThrows(IllegalArgumentException.class, () -> empty.search(new float[4], 0, 10, null));
        assertThrows(IllegalArgumentException.class, () -> new HnswIndex(4, 1, 8, 0L));

        empty.add(7, VectorMath.normalize(new float[]{1, 2, 3, 4}));
        List<HnswIndex.Neighbor> one = empty.search(VectorMath.normalize(new float[]{1, 2, 3, 4}), 5, 10, null);
        assertEquals(1, one.size());
        assertEquals(7L, one.get(0).documentId());
    }

    @Test
    @DisplayName("Concurrent searches during inserts never fail")
    void concurrentReadsAndWrites() throws Exception {
        HnswIndex shared = new HnswIndex(DIM, 8, 64, 5L);
        float[][] data = clusteredVectors(800, DIM, 8, 11L);
        for (int i = 0; i < 100; i++) shared.add(i + 1, data[i]);

        List<Thread> readers = new ArrayList<>();
        List<Throwable> errors = java.util.Collections.synchronizedList(new ArrayList<>());
        for (int r = 0; r < 4; r++) {
            readers.add(Thread.ofVirtual().start(() -> {
                try {
                    for (int q = 0; q < 300; q++) shared.search(data[q % data.length], 5, 32, null);
                } catch (Throwable t) {
                    errors.add(t);
                }
            }));
        }
        for (int i = 100; i < data.length; i++) shared.add(i + 1, data[i]);
        for (Thread t : readers) t.join();
        assertTrue(errors.isEmpty(), "Concurrent search failed: " + errors);
        assertEquals(800, shared.size());
    }
}
