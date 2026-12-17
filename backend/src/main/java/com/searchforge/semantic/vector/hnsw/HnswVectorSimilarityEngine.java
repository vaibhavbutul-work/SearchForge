package com.searchforge.semantic.vector.hnsw;

import com.searchforge.lifecycle.filter.ActiveDocumentFilter;
import com.searchforge.semantic.vector.DocumentVector;
import com.searchforge.semantic.vector.ExactVectorSimilarityEngine;
import com.searchforge.semantic.vector.VectorMath;
import com.searchforge.semantic.vector.VectorSearchResult;
import com.searchforge.semantic.vector.VectorSimilarityEngine;
import com.searchforge.semantic.vector.VectorStorage;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.context.annotation.Primary;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Vector search engine that routes between exact brute-force search and the HNSW graph index.
 *
 * <ul>
 *   <li>{@code exact}: always scan every vector (perfect recall, O(n) per query).</li>
 *   <li>{@code hnsw}: always use the approximate graph (sub-linear per query).</li>
 *   <li>{@code auto} (default): exact below {@code autoThreshold} vectors, where a scan is already fast and
 *       perfect, and HNSW above it.</li>
 * </ul>
 *
 * The graph mirrors {@link VectorStorage} lazily: each query compares the storage's modification counter and
 * applies only the differences (inserts, updates, deletes). When tombstones exceed 30% of the graph it is rebuilt.
 */
@Service
@Primary
public class HnswVectorSimilarityEngine implements VectorSimilarityEngine {

    private static final Logger log = LoggerFactory.getLogger(HnswVectorSimilarityEngine.class);
    private static final double REBUILD_DELETED_RATIO = 0.3;
    private static final long SEED = 42L;

    private final VectorStorage storage;
    private final ExactVectorSimilarityEngine exactEngine;
    private final ActiveDocumentFilter activeDocumentFilter;
    private final HnswProperties properties;

    private final Object syncLock = new Object();
    private volatile HnswIndex index;
    private volatile long syncedVersion = Long.MIN_VALUE;
    /** Identity of the DocumentVector last indexed per document, to detect in-place updates. */
    private final Map<Long, DocumentVector> indexedVectors = new HashMap<>();

    @Autowired
    public HnswVectorSimilarityEngine(VectorStorage storage,
                                      ExactVectorSimilarityEngine exactEngine,
                                      @Autowired(required = false) ActiveDocumentFilter activeDocumentFilter,
                                      HnswProperties properties) {
        this.storage = storage;
        this.exactEngine = exactEngine;
        this.activeDocumentFilter = activeDocumentFilter;
        this.properties = properties;
    }

    @Override
    public List<VectorSearchResult> search(float[] queryVector, int topK) {
        return searchWithTotal(queryVector, topK).results();
    }

    @Override
    public VectorSearchPage searchWithTotal(float[] queryVector, int topK) {
        if (!useHnsw()) {
            return exactEngine.searchWithTotal(queryVector, topK);
        }
        if (queryVector == null) {
            throw new IllegalArgumentException("Query vector cannot be null");
        }
        if (queryVector.length != storage.dimensions()) {
            throw new IllegalArgumentException(String.format(
                    "Query vector dimension mismatch: expected %d dimensions but got %d",
                    storage.dimensions(), queryVector.length));
        }
        if (topK <= 0) {
            throw new IllegalArgumentException("topK must be positive, got: " + topK);
        }

        HnswIndex current = syncIndex();
        if (current.size() == 0) {
            return new VectorSearchPage(Collections.emptyList(), 0);
        }

        float[] normalizedQuery = VectorMath.normalize(queryVector);
        List<HnswIndex.Neighbor> neighbors = current.search(normalizedQuery, topK, properties.getEfSearch(),
                activeDocumentFilter != null ? activeDocumentFilter::isActive : null);

        List<VectorSearchResult> results = new ArrayList<>(neighbors.size());
        for (int i = 0; i < neighbors.size(); i++) {
            HnswIndex.Neighbor neighbor = neighbors.get(i);
            results.add(new VectorSearchResult(neighbor.documentId(), neighbor.similarity(), i + 1));
        }
        // Every live vector is a potential match in dense retrieval, mirroring the exact engine's semantics
        return new VectorSearchPage(Collections.unmodifiableList(results), current.size());
    }

    /** Which strategy the next query will use: "exact" or "hnsw". */
    public String activeStrategy() {
        return useHnsw() ? "hnsw" : "exact";
    }

    private boolean useHnsw() {
        return switch (properties.getIndex().toLowerCase()) {
            case "hnsw" -> true;
            case "exact" -> false;
            default -> storage.size() >= properties.getAutoThreshold();
        };
    }

    /** Applies storage changes to the graph if the storage version moved since the last sync. */
    HnswIndex syncIndex() {
        long version = storage.version();
        HnswIndex current = index;
        if (current != null && version >= 0 && version == syncedVersion) {
            return current;
        }

        synchronized (syncLock) {
            version = storage.version();
            if (index != null && version >= 0 && version == syncedVersion) {
                return index;
            }
            long start = System.nanoTime();

            if (index == null || index.deletedRatio() > REBUILD_DELETED_RATIO) {
                index = new HnswIndex(storage.dimensions(), properties.getM(), properties.getEfConstruction(), SEED);
                indexedVectors.clear();
            }

            Map<DocumentVector, Boolean> seen = new IdentityHashMap<>();
            int[] changes = {0};
            storage.forEachVector(vector -> {
                seen.put(vector, Boolean.TRUE);
                DocumentVector previous = indexedVectors.get(vector.getDocumentId());
                if (previous != vector) {
                    index.add(vector.getDocumentId(), vector.getValuesDirect());
                    indexedVectors.put(vector.getDocumentId(), vector);
                    changes[0]++;
                }
            });

            Set<Long> indexedIds = Set.copyOf(indexedVectors.keySet());
            for (Long documentId : indexedIds) {
                DocumentVector indexed = indexedVectors.get(documentId);
                if (!seen.containsKey(indexed)) {
                    index.remove(documentId);
                    indexedVectors.remove(documentId);
                    changes[0]++;
                }
            }

            syncedVersion = version;
            if (changes[0] > 0) {
                log.info("HNSW index synced: {} changes applied, {} live vectors, {} layers ({} ms)",
                        changes[0], index.size(), index.maxLevel() + 1, (System.nanoTime() - start) / 1_000_000);
            }
            return index;
        }
    }
}
