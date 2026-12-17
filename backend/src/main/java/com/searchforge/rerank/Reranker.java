package com.searchforge.rerank;

import java.util.List;

/**
 * Second-stage relevance model that scores (query, passage) pairs jointly.
 */
public interface Reranker {

    String name();

    /** Whether the model can run in this environment (e.g. its model file exists). */
    boolean isAvailable();

    /** Returns one relevance score per passage, in input order; higher is more relevant. */
    float[] score(String query, List<String> passages);
}
