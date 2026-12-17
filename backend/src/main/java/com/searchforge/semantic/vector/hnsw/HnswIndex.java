package com.searchforge.semantic.vector.hnsw;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.BitSet;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;
import java.util.SplittableRandom;
import java.util.concurrent.locks.ReentrantReadWriteLock;
import java.util.function.LongPredicate;

/**
 * Hierarchical Navigable Small World (HNSW) graph for approximate nearest-neighbour search,
 * implemented from scratch after Malkov &amp; Yashunin, "Efficient and robust approximate nearest neighbor
 * search using Hierarchical Navigable Small World graphs" (2016).
 *
 * <h2>How it works</h2>
 * <ul>
 *   <li>Every vector becomes a node and is assigned a random maximum layer {@code l = floor(-ln(U) * mL)},
 *       so higher layers are exponentially sparser, like a skip list.</li>
 *   <li>Search starts at the entry point on the top layer and greedily walks to the closest neighbour,
 *       dropping one layer at a time. On layer 0 a best-first beam search of width {@code ef} collects candidates.</li>
 *   <li>Insertion runs the same search and links the new node to {@code M} neighbours per layer chosen with the
 *       paper's diversity heuristic (Algorithm 4), which keeps long-range links and avoids clustered dead ends.</li>
 * </ul>
 *
 * <p>Vectors must be L2-normalized; distance is {@code 1 - dot(a, b)} (cosine distance).
 * Deletes are tombstones: the node keeps routing traffic but is never returned. Updates insert a fresh node.
 * Readers share a read lock and writers take the write lock, so searches run concurrently.</p>
 */
public final class HnswIndex {

    /** One search hit: document id and cosine similarity. */
    public record Neighbor(long documentId, float similarity) {}

    private static final class Node {
        final long documentId;
        final float[] vector;
        final int level;
        final int[][] links;     // links[layer] = neighbour node ids
        final int[] linkCounts;  // number of valid entries in links[layer]
        volatile boolean deleted;

        Node(long documentId, float[] vector, int level, int m, int m0) {
            this.documentId = documentId;
            this.vector = vector;
            this.level = level;
            this.links = new int[level + 1][];
            this.linkCounts = new int[level + 1];
            for (int layer = 0; layer <= level; layer++) {
                links[layer] = new int[layer == 0 ? m0 : m];
            }
        }
    }

    private record Candidate(int node, float distance) {}

    private static final Comparator<Candidate> NEAREST_FIRST = Comparator.comparingDouble(Candidate::distance);
    private static final Comparator<Candidate> FARTHEST_FIRST = NEAREST_FIRST.reversed();

    private final int dimensions;
    private final int m;
    private final int m0;
    private final int efConstruction;
    private final double levelMultiplier;
    private final SplittableRandom random;

    private final List<Node> nodes = new ArrayList<>();
    private final Map<Long, Integer> liveNodeByDocument = new HashMap<>();
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    private int entryPoint = -1;
    private int maxLevel = -1;
    private int deletedCount = 0;

    /**
     * @param dimensions     vector dimensionality
     * @param m              max links per node on layers above 0 (layer 0 allows 2M); typical 12-48
     * @param efConstruction beam width while building; higher = better graph, slower inserts
     * @param seed           RNG seed for reproducible layer assignment
     */
    public HnswIndex(int dimensions, int m, int efConstruction, long seed) {
        if (dimensions <= 0 || m < 2 || efConstruction < m) {
            throw new IllegalArgumentException("Invalid HNSW parameters: dimensions=" + dimensions
                    + ", m=" + m + ", efConstruction=" + efConstruction);
        }
        this.dimensions = dimensions;
        this.m = m;
        this.m0 = 2 * m;
        this.efConstruction = efConstruction;
        this.levelMultiplier = 1.0 / Math.log(m);
        this.random = new SplittableRandom(seed);
    }

    /** Inserts or replaces the vector for a document. The vector must be L2-normalized. */
    public void add(long documentId, float[] normalizedVector) {
        if (normalizedVector == null || normalizedVector.length != dimensions) {
            throw new IllegalArgumentException("Vector must have " + dimensions + " dimensions");
        }
        float[] vector = normalizedVector.clone();

        lock.writeLock().lock();
        try {
            removeLocked(documentId);

            int level = (int) Math.floor(-Math.log(1.0 - random.nextDouble()) * levelMultiplier);
            int nodeId = nodes.size();
            Node node = new Node(documentId, vector, level, m, m0);
            nodes.add(node);
            liveNodeByDocument.put(documentId, nodeId);

            if (entryPoint < 0) {
                entryPoint = nodeId;
                maxLevel = level;
                return;
            }

            int current = entryPoint;
            float currentDistance = distance(vector, nodes.get(current).vector);

            // Greedy descent through layers above the new node's level
            for (int layer = maxLevel; layer > level; layer--) {
                Candidate closest = greedyClosest(vector, current, currentDistance, layer);
                current = closest.node();
                currentDistance = closest.distance();
            }

            // Link the node on every layer it participates in
            List<Candidate> entryPoints = List.of(new Candidate(current, currentDistance));
            for (int layer = Math.min(level, maxLevel); layer >= 0; layer--) {
                List<Candidate> candidates = searchLayer(vector, entryPoints, efConstruction, layer);
                int maxLinks = layer == 0 ? m0 : m;
                List<Candidate> selected = selectNeighbors(candidates, Math.min(m, maxLinks));

                for (Candidate neighbor : selected) {
                    addLink(node, layer, neighbor.node());
                    addLinkWithPruning(nodes.get(neighbor.node()), layer, nodeId, maxLinks);
                }
                entryPoints = candidates;
            }

            if (level > maxLevel) {
                maxLevel = level;
                entryPoint = nodeId;
            }
        } finally {
            lock.writeLock().unlock();
        }
    }

    /** Marks a document's node as deleted. Returns true if a live node existed. */
    public boolean remove(long documentId) {
        lock.writeLock().lock();
        try {
            return removeLocked(documentId);
        } finally {
            lock.writeLock().unlock();
        }
    }

    private boolean removeLocked(long documentId) {
        Integer existing = liveNodeByDocument.remove(documentId);
        if (existing == null) {
            return false;
        }
        nodes.get(existing).deleted = true;
        deletedCount++;
        return true;
    }

    /**
     * Approximate top-k search.
     *
     * @param normalizedQuery L2-normalized query vector
     * @param k               number of results
     * @param efSearch        beam width (clamped to at least k); higher = better recall, slower
     * @param accept          optional extra filter (e.g. only active documents); null accepts all
     */
    public List<Neighbor> search(float[] normalizedQuery, int k, int efSearch, LongPredicate accept) {
        if (normalizedQuery == null || normalizedQuery.length != dimensions) {
            throw new IllegalArgumentException("Query vector must have " + dimensions + " dimensions");
        }
        if (k <= 0) {
            throw new IllegalArgumentException("k must be positive, got: " + k);
        }

        lock.readLock().lock();
        try {
            if (entryPoint < 0 || liveNodeByDocument.isEmpty()) {
                return List.of();
            }

            int ef = Math.max(efSearch, k);
            int total = nodes.size();
            while (true) {
                List<Neighbor> results = searchLocked(normalizedQuery, k, ef, accept);
                // Tombstones and filters can starve the beam; widen it until k results or the whole graph is covered
                if (results.size() >= k || ef >= total) {
                    return results;
                }
                ef = Math.min(total, ef * 2);
            }
        } finally {
            lock.readLock().unlock();
        }
    }

    private List<Neighbor> searchLocked(float[] query, int k, int ef, LongPredicate accept) {
        int current = entryPoint;
        float currentDistance = distance(query, nodes.get(current).vector);
        for (int layer = maxLevel; layer > 0; layer--) {
            Candidate closest = greedyClosest(query, current, currentDistance, layer);
            current = closest.node();
            currentDistance = closest.distance();
        }

        List<Candidate> candidates = searchLayer(query, List.of(new Candidate(current, currentDistance)), ef, 0);
        List<Neighbor> results = new ArrayList<>(k);
        for (Candidate candidate : candidates) {
            Node node = nodes.get(candidate.node());
            if (node.deleted || (accept != null && !accept.test(node.documentId))) {
                continue;
            }
            results.add(new Neighbor(node.documentId, 1.0f - candidate.distance()));
            if (results.size() == k) {
                break;
            }
        }
        return results;
    }

    /** Greedy walk on one layer: move to any closer neighbour until none is closer (ef = 1 search). */
    private Candidate greedyClosest(float[] query, int start, float startDistance, int layer) {
        int current = start;
        float currentDistance = startDistance;
        boolean improved = true;
        while (improved) {
            improved = false;
            Node node = nodes.get(current);
            int count = node.linkCounts[layer];
            int[] links = node.links[layer];
            for (int i = 0; i < count; i++) {
                int neighbor = links[i];
                float d = distance(query, nodes.get(neighbor).vector);
                if (d < currentDistance) {
                    currentDistance = d;
                    current = neighbor;
                    improved = true;
                }
            }
        }
        return new Candidate(current, currentDistance);
    }

    /**
     * Best-first beam search on one layer (Algorithm 2). Returns up to {@code ef} nodes sorted nearest first.
     * Deleted nodes are still traversed so the graph stays connected.
     */
    private List<Candidate> searchLayer(float[] query, List<Candidate> entryPoints, int ef, int layer) {
        BitSet visited = new BitSet(nodes.size());
        PriorityQueue<Candidate> toExplore = new PriorityQueue<>(NEAREST_FIRST);
        PriorityQueue<Candidate> best = new PriorityQueue<>(FARTHEST_FIRST);

        for (Candidate entry : entryPoints) {
            if (!visited.get(entry.node())) {
                visited.set(entry.node());
                toExplore.add(entry);
                best.add(entry);
            }
        }
        while (best.size() > ef) {
            best.poll();
        }

        while (!toExplore.isEmpty()) {
            Candidate closest = toExplore.poll();
            if (best.size() >= ef && closest.distance() > best.peek().distance()) {
                break; // every remaining candidate is farther than our worst kept result
            }
            Node node = nodes.get(closest.node());
            if (layer > node.level) {
                continue;
            }
            int count = node.linkCounts[layer];
            int[] links = node.links[layer];
            for (int i = 0; i < count; i++) {
                int neighbor = links[i];
                if (visited.get(neighbor)) {
                    continue;
                }
                visited.set(neighbor);
                float d = distance(query, nodes.get(neighbor).vector);
                if (best.size() < ef || d < best.peek().distance()) {
                    Candidate candidate = new Candidate(neighbor, d);
                    toExplore.add(candidate);
                    best.add(candidate);
                    if (best.size() > ef) {
                        best.poll();
                    }
                }
            }
        }

        List<Candidate> result = new ArrayList<>(best);
        result.sort(NEAREST_FIRST);
        return result;
    }

    /**
     * Neighbour selection heuristic (Algorithm 4): keep a candidate only if it is closer to the base node than to
     * every neighbour already selected. This prefers neighbours in different directions, which preserves
     * long-range connectivity. Pruned candidates backfill remaining slots.
     */
    private List<Candidate> selectNeighbors(List<Candidate> candidatesNearestFirst, int limit) {
        if (candidatesNearestFirst.size() <= limit) {
            return candidatesNearestFirst;
        }
        List<Candidate> selected = new ArrayList<>(limit);
        List<Candidate> discarded = new ArrayList<>();
        for (Candidate candidate : candidatesNearestFirst) {
            if (selected.size() >= limit) {
                break;
            }
            float[] candidateVector = nodes.get(candidate.node()).vector;
            boolean diverse = true;
            for (Candidate chosen : selected) {
                if (distance(candidateVector, nodes.get(chosen.node()).vector) < candidate.distance()) {
                    diverse = false;
                    break;
                }
            }
            if (diverse) {
                selected.add(candidate);
            } else {
                discarded.add(candidate);
            }
        }
        for (int i = 0; i < discarded.size() && selected.size() < limit; i++) {
            selected.add(discarded.get(i));
        }
        return selected;
    }

    private static void addLink(Node node, int layer, int target) {
        node.links[layer][node.linkCounts[layer]++] = target;
    }

    /** Adds a back-link; if the neighbour is full, re-selects its links with the diversity heuristic. */
    private void addLinkWithPruning(Node neighbor, int layer, int target, int maxLinks) {
        if (neighbor.linkCounts[layer] < maxLinks) {
            addLink(neighbor, layer, target);
            return;
        }
        List<Candidate> candidates = new ArrayList<>(maxLinks + 1);
        for (int i = 0; i < neighbor.linkCounts[layer]; i++) {
            int existing = neighbor.links[layer][i];
            candidates.add(new Candidate(existing, distance(neighbor.vector, nodes.get(existing).vector)));
        }
        candidates.add(new Candidate(target, distance(neighbor.vector, nodes.get(target).vector)));
        candidates.sort(NEAREST_FIRST);
        List<Candidate> kept = selectNeighbors(candidates, maxLinks);
        Arrays.fill(neighbor.links[layer], 0);
        neighbor.linkCounts[layer] = 0;
        for (Candidate candidate : kept) {
            addLink(neighbor, layer, candidate.node());
        }
    }

    private static float distance(float[] a, float[] b) {
        float dot = 0f;
        for (int i = 0; i < a.length; i++) {
            dot += a[i] * b[i];
        }
        return 1.0f - dot;
    }

    /** Number of live (non-deleted) documents. */
    public int size() {
        lock.readLock().lock();
        try {
            return liveNodeByDocument.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    /** Fraction of graph nodes that are tombstones; callers rebuild when this grows large. */
    public double deletedRatio() {
        lock.readLock().lock();
        try {
            return nodes.isEmpty() ? 0.0 : (double) deletedCount / nodes.size();
        } finally {
            lock.readLock().unlock();
        }
    }

    public boolean contains(long documentId) {
        lock.readLock().lock();
        try {
            return liveNodeByDocument.containsKey(documentId);
        } finally {
            lock.readLock().unlock();
        }
    }

    public int maxLevel() {
        lock.readLock().lock();
        try {
            return maxLevel;
        } finally {
            lock.readLock().unlock();
        }
    }

    public int dimensions() {
        return dimensions;
    }

    /** Document ids of live nodes (snapshot). */
    public List<Long> documentIds() {
        lock.readLock().lock();
        try {
            return Collections.unmodifiableList(new ArrayList<>(liveNodeByDocument.keySet()));
        } finally {
            lock.readLock().unlock();
        }
    }
}
