# HNSW vs Exact Vector Search — Evaluation

SearchForge ships a from-scratch **Hierarchical Navigable Small World (HNSW)** index
(`backend/src/main/java/com/searchforge/semantic/vector/hnsw/HnswIndex.java`) beside the exact brute-force engine.
This report measures how much speed HNSW buys and how much recall it gives up.

## Setup

| Parameter | Value |
| :--- | :--- |
| Dimensions | 384 (same as `all-MiniLM-L6-v2`) |
| Graph parameters | `M = 16` (layer 0: 32 links), `efConstruction = 200` |
| Queries | 300 held-out queries, top-10 |
| Ground truth | Exact engine (`ExactVectorSimilarityEngine`), full scan |
| Metric | Recall@10 = share of the true top-10 that HNSW returns |
| Hardware | Developer laptop, single thread per query, JDK 21 |
| Reproduce | `cd backend && ./mvnw test -Dtest=HnswBenchmarkTest -Dhnsw.benchmark=true` |

## Datasets

* **manifold-24d** — a clustered 24-dimensional latent space linearly projected to 384-D plus small noise.
  Sentence embeddings behave like this: they occupy a low-dimensional subspace of their ambient space.
* **isotropic-clusters** — 100 cluster centres plus independent noise in *all* 384 dimensions. A deliberate
  worst case: within a cluster, every pair of points is almost equidistant (the "curse of dimensionality"),
  so no graph index can navigate it reliably. Included to show where approximate search breaks down.

## Results

| Dataset | Vectors | Build (s) | ef | Recall@10 | Exact p50 (ms) | HNSW p50 (ms) | Speedup |
|---|---:|---:|---:|---:|---:|---:|---:|
| manifold-24d | 10,000 | 9.0 | 16 | 0.999 | 6.29 | 0.071 | 88x |
| manifold-24d | 10,000 | 9.0 | 64 | 1.000 | 6.29 | 0.330 | 19x |
| manifold-24d | 10,000 | 9.0 | 256 | 1.000 | 6.29 | 0.677 | 9x |
| manifold-24d | 50,000 | 68.6 | 16 | 0.991 | 48.29 | 0.160 | 302x |
| manifold-24d | 50,000 | 68.6 | 64 | 1.000 | 48.29 | 0.292 | 166x |
| manifold-24d | 50,000 | 68.6 | 256 | 1.000 | 48.29 | 0.766 | 63x |
| isotropic-clusters | 10,000 | 12.8 | 64 | 0.768 | 9.41 | 0.319 | 30x |
| isotropic-clusters | 10,000 | 12.8 | 256 | 0.975 | 9.41 | 0.844 | 11x |
| isotropic-clusters | 50,000 | 64.2 | 64 | 0.440 | 48.15 | 0.357 | 135x |
| isotropic-clusters | 50,000 | 64.2 | 256 | 0.687 | 48.15 | 0.868 | 55x |

## Takeaways

1. **Exact search grows linearly; HNSW barely grows.** Going from 10k to 50k vectors made exact search ~8x slower
   (6.3 → 48 ms) while HNSW at `ef = 64` stayed under 0.35 ms.
2. **On embedding-like data, HNSW is effectively lossless.** Recall@10 ≥ 0.99 at every `ef`, and 1.000 from `ef = 32`.
3. **`ef` is the recall/latency dial.** Doubling it roughly doubles query time and closes the recall gap.
   SearchForge defaults to `efSearch = 100`.
4. **Approximate search has a failure mode.** On isotropic high-dimensional noise, recall collapses as the
   collection grows. This is why the engine keeps exact search as a fallback, and why recall must be measured on
   data shaped like production data.
5. **Build cost is the trade-off.** Inserts cost ~1.3 ms each (single-threaded) versus zero for exact search, so the
   graph is built lazily and updated incrementally.

## How SearchForge uses it

`semantic.vector.index` selects the strategy (`HnswVectorSimilarityEngine`):

| Value | Behaviour |
| :--- | :--- |
| `auto` (default) | Exact scan below `auto-threshold` (5,000) vectors, where it is already fast and perfect; HNSW above |
| `exact` | Always scan (perfect recall, O(n)) |
| `hnsw` | Always use the graph |

The graph mirrors the vector store through a modification counter: each query applies only the inserts,
updates and deletes made since the last sync. Deletes are tombstones that keep routing traffic but are never
returned; when tombstones pass 30% of the graph it is rebuilt. Active-document filters are applied during search,
and the beam widens automatically when filtering would leave fewer than *k* results.
