package com.searchforge.semantic.vector.hnsw;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for the vector index used by semantic and hybrid search.
 */
@ConfigurationProperties(prefix = "semantic.vector")
public class HnswProperties {

    /** "auto" (exact below autoThreshold vectors, HNSW above), "exact", or "hnsw". */
    private String index = "auto";

    /** Collection size at which "auto" switches from exact scan to HNSW. */
    private int autoThreshold = 5000;

    /** Max graph links per node on upper layers (layer 0 allows 2M). */
    private int m = 16;

    /** Beam width while building the graph. */
    private int efConstruction = 200;

    /** Beam width while searching: the recall/latency knob. */
    private int efSearch = 100;

    public String getIndex() { return index; }
    public void setIndex(String index) { this.index = index != null ? index : "auto"; }
    public int getAutoThreshold() { return autoThreshold; }
    public void setAutoThreshold(int autoThreshold) { this.autoThreshold = autoThreshold; }
    public int getM() { return m; }
    public void setM(int m) { this.m = m; }
    public int getEfConstruction() { return efConstruction; }
    public void setEfConstruction(int efConstruction) { this.efConstruction = efConstruction; }
    public int getEfSearch() { return efSearch; }
    public void setEfSearch(int efSearch) { this.efSearch = efSearch; }
}
