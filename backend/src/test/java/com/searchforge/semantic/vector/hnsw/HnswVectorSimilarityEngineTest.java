package com.searchforge.semantic.vector.hnsw;

import com.searchforge.semantic.vector.ExactVectorSimilarityEngine;
import com.searchforge.semantic.vector.InMemoryVectorStorage;
import com.searchforge.semantic.vector.VectorSearchResult;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("HnswVectorSimilarityEngine Routing and Sync Tests")
class HnswVectorSimilarityEngineTest {

    private static final int DIM = 32;
    private InMemoryVectorStorage storage;
    private HnswProperties properties;
    private HnswVectorSimilarityEngine engine;

    @BeforeEach
    void setUp() {
        storage = new InMemoryVectorStorage(DIM);
        properties = new HnswProperties();
        engine = new HnswVectorSimilarityEngine(storage, new ExactVectorSimilarityEngine(storage), null, properties);
        float[][] data = HnswIndexTest.clusteredVectors(300, DIM, 6, 21L);
        for (int i = 0; i < data.length; i++) storage.put(i + 1, data[i]);
    }

    @Test
    @DisplayName("Auto mode uses exact search below the threshold and HNSW above it")
    void autoRouting() {
        properties.setAutoThreshold(1000);
        assertEquals("exact", engine.activeStrategy());
        properties.setAutoThreshold(100);
        assertEquals("hnsw", engine.activeStrategy());
        properties.setIndex("exact");
        assertEquals("exact", engine.activeStrategy());
    }

    @Test
    @DisplayName("HNSW results agree with exact results on the top hit and report total matches")
    void agreesWithExact() {
        properties.setIndex("hnsw");
        float[] query = storage.get(50L).orElseThrow().getValues();
        var page = engine.searchWithTotal(query, 5);
        var exact = new ExactVectorSimilarityEngine(storage).searchWithTotal(query, 5);

        assertEquals(exact.results().get(0).documentId(), page.results().get(0).documentId());
        assertEquals(300, page.totalMatches());
        assertEquals(1, page.results().get(0).rank());
    }

    @Test
    @DisplayName("Storage inserts, updates and deletes are reflected on the next query")
    void syncsWithStorage() {
        properties.setIndex("hnsw");
        float[] probe = storage.get(10L).orElseThrow().getValues();
        assertEquals(10L, engine.search(probe, 1).get(0).documentId());

        storage.remove(10L);
        List<VectorSearchResult> afterDelete = engine.search(probe, 3);
        assertTrue(afterDelete.stream().noneMatch(r -> r.documentId() == 10L));

        storage.put(9999L, probe);
        assertEquals(9999L, engine.search(probe, 1).get(0).documentId());

        float[] other = storage.get(200L).orElseThrow().getValues();
        storage.put(9999L, other); // update in place
        List<VectorSearchResult> afterUpdate = engine.search(probe, 3);
        assertTrue(afterUpdate.stream().noneMatch(r -> r.documentId() == 9999L && r.similarityScore() > 0.999f));
    }

    @Test
    @DisplayName("Invalid queries are rejected consistently with the exact engine")
    void validation() {
        properties.setIndex("hnsw");
        assertThrows(IllegalArgumentException.class, () -> engine.search(new float[DIM + 1], 5));
        assertThrows(IllegalArgumentException.class, () -> engine.search(new float[DIM], 0));
        assertThrows(IllegalArgumentException.class, () -> engine.search(null, 5));
    }
}
