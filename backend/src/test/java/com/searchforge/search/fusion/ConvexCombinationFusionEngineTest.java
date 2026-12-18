package com.searchforge.search.fusion;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("Convex combination fusion")
class ConvexCombinationFusionEngineTest {

    private static Map<String, List<RankedItem>> lists() {
        Map<String, List<RankedItem>> lists = new LinkedHashMap<>();
        lists.put("bm25", List.of(new RankedItem(1, 1, 12.0, "bm25"), new RankedItem(2, 2, 6.0, "bm25"),
                new RankedItem(3, 3, 2.0, "bm25")));
        lists.put("semantic", List.of(new RankedItem(3, 1, 0.90, "semantic"), new RankedItem(2, 2, 0.80, "semantic"),
                new RankedItem(4, 3, 0.20, "semantic")));
        return lists;
    }

    @Test
    @DisplayName("Min-max normalizes each list and weights semantic by alpha")
    void weightedNormalizedSum() {
        List<FusedDocumentResult> fused = new ConvexCombinationFusionEngine(0.5).fuse(lists(), 10);
        // doc2: 0.5 * (6-2)/10 + 0.5 * (0.8-0.2)/0.7 = 0.2 + 0.4286
        FusedDocumentResult doc2 = fused.stream().filter(f -> f.documentId() == 2).findFirst().orElseThrow();
        assertEquals(0.2 + 0.5 * (0.6 / 0.7), doc2.rrfScore(), 1e-9);
        assertEquals(1, fused.get(0).finalRank());
        assertEquals(4, fused.size());
    }

    @Test
    @DisplayName("Alpha 0 is pure BM25 order, alpha 1 is pure semantic order")
    void extremes() {
        assertEquals(1L, new ConvexCombinationFusionEngine(0.0).fuse(lists(), 1).get(0).documentId());
        assertEquals(3L, new ConvexCombinationFusionEngine(1.0).fuse(lists(), 1).get(0).documentId());
    }

    @Test
    @DisplayName("Handles constant lists, empty input and rejects invalid alpha")
    void edgeCases() {
        Map<String, List<RankedItem>> single = Map.of("bm25", List.of(new RankedItem(9, 1, 3.0, "bm25")));
        assertEquals(1, new ConvexCombinationFusionEngine(0.5).fuse(single, 5).size());
        assertTrue(new ConvexCombinationFusionEngine(0.5).fuse(Map.of(), 5).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> new ConvexCombinationFusionEngine(1.5));
    }

    @Test
    @DisplayName("Configured engine picks the method from properties")
    void configured() {
        FusionProperties properties = new FusionProperties();
        assertTrue(new ConfiguredFusionEngine(properties).description().startsWith("convex"));
        properties.setMethod("rrf");
        properties.setRrfConstant(20);
        assertEquals("rrf(k=20, w_bm25=1.00, w_semantic=1.00)", new ConfiguredFusionEngine(properties).description());
    }
}
