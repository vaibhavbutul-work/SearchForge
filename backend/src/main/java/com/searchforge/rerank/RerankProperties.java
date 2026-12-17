package com.searchforge.rerank;

import org.springframework.boot.context.properties.ConfigurationProperties;

import java.io.File;

/**
 * Configuration for cross-encoder reranking of first-stage search results.
 */
@ConfigurationProperties(prefix = "search.rerank")
public class RerankProperties {

    /** Master switch; when false, rerank requests are ignored. */
    private boolean enabled = true;

    /** Path to the cross-encoder ONNX model; blank probes the default download cache. */
    private String modelPath = "";

    /** How many top first-stage candidates are rescored. Reranking cost grows linearly with this. */
    private int depth = 20;

    /** Max tokens per (query, passage) pair fed to the model. */
    private int maxSequenceLength = 256;

    /** Characters of document text (title first) used as the passage. */
    private int maxPassageChars = 1200;

    public String resolveModelPath() {
        if (modelPath != null && !modelPath.isBlank()) {
            return modelPath.trim();
        }
        String env = System.getenv("SEARCHFORGE_RERANK_MODEL_PATH");
        if (env != null && !env.isBlank()) {
            return env.trim();
        }
        String fileName = "ms-marco-MiniLM-L-6-v2.onnx";
        for (String candidate : new String[]{
                System.getProperty("user.home") + File.separator + ".cache" + File.separator + "searchforge" + File.separator + fileName,
                "models" + File.separator + fileName,
                "/app/models/" + fileName}) {
            if (new File(candidate).isFile()) {
                return candidate;
            }
        }
        return "";
    }

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public String getModelPath() { return modelPath; }
    public void setModelPath(String modelPath) { this.modelPath = modelPath; }
    public int getDepth() { return depth; }
    public void setDepth(int depth) { this.depth = depth; }
    public int getMaxSequenceLength() { return maxSequenceLength; }
    public void setMaxSequenceLength(int maxSequenceLength) { this.maxSequenceLength = maxSequenceLength; }
    public int getMaxPassageChars() { return maxPassageChars; }
    public void setMaxPassageChars(int maxPassageChars) { this.maxPassageChars = maxPassageChars; }
}
