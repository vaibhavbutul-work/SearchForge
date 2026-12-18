# Hybrid Fusion Tuning

Hybrid search runs BM25 and semantic retrieval, then merges the two ranked lists. This experiment chose how to
merge them, using the project's 48 graded benchmark queries and real ONNX embeddings (`all-MiniLM-L6-v2`).

Reproduce: `./mvnw test -Dtest=FusionTuningExperimentTest` (code: `FusionTuningExperiment`).

## Candidates

| Family | Formula | Grid |
|---|---|---|
| Reciprocal Rank Fusion | `sum_r w_r / (k + rank_r(d))`, using ranks only | k ∈ {1, 5, 10, 20, 40, 60, 100} × semantic weight ∈ {0.5 … 2.0} (42 configs) |
| Convex combination | `α · minmax(semantic) + (1 − α) · minmax(bm25)`, using normalized scores (Bruch et al., TOIS 2023) | α ∈ {0.00, 0.05, … 1.00} (21 configs) |

## Method

1. Score all 63 configurations on the **DEV + TUNING** splits (36 queries), ranked by NDCG@10, then MRR.
2. Take the best RRF and best convex configuration and evaluate them **once** on the held-out **EVAL** split
   (12 queries), next to the previous default, RRF k=60.
3. Ship the configuration that won on the tuning data. Choosing by the held-out numbers would leak the test set.

## Results

Tuning split, convex α sweep (NDCG@10): a broad plateau from α≈0.30 to 0.65, peaking at **α = 0.60 (0.9788,
MRR 1.000)**. Pure BM25 (α=0) scores 0.9394 and pure semantic (α=1) 0.9542, so combining helps clearly.

Held-out EVAL split (12 queries, never used for tuning):

| Configuration | NDCG@10 | NDCG@5 | MRR |
|---|---:|---:|---:|
| RRF k=60 (previous default) | 0.8976 | 0.8616 | 0.9583 |
| **Convex α=0.60 (new default)** | **0.9103** | **0.8820** | 0.9583 |
| RRF k=1 (best RRF on tuning) | 0.9203 | 0.8991 | 1.0000 |

## Takeaways

- Both tuned configurations beat the k=60 default on unseen queries, so tuning generalizes.
- The textbook k=60 is a poor fit for a small, high-precision corpus: lower k (trusting each retriever's top hits
  more) was better throughout the grid.
- RRF k=1 happened to score higher on the 12 held-out queries, but it was not the tuning winner. Switching to it
  after seeing the test results would overfit the test set. With 12 queries, the two tuned options are within
  noise of each other.
- Settings: `search.fusion.method` (`convex` | `rrf`), `search.fusion.alpha`, `search.fusion.rrf-constant`,
  `search.fusion.bm25-weight`, `search.fusion.semantic-weight`.
