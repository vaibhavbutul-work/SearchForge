package com.searchforge.answer;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for cited answer generation (retrieval-augmented generation).
 */
@ConfigurationProperties(prefix = "searchforge.answer")
public class AnswerProperties {

    /**
     * "auto" (free only: a running local Ollama, otherwise extractive quotes), "ollama", "extractive",
     * or "claude" (paid API, only when selected explicitly).
     */
    private String provider = "auto";

    /** Ollama server URL; install from https://ollama.com and run "ollama pull llama3.2:3b". */
    private String ollamaUrl = "http://localhost:11434";

    /** Local model used through Ollama. Small models such as llama3.2:3b run on a laptop CPU. */
    private String ollamaModel = "llama3.2:3b";

    /** Generation timeout for Ollama; CPU-only machines can take tens of seconds. */
    private int ollamaTimeoutSeconds = 90;

    /** Claude model, used only with provider=claude. */
    private String model = "claude-opus-5-5";

    /** Reasoning effort for generative answers: low, medium, high, xhigh or max. */
    private String effort = "medium";

    /** Number of top-ranked documents passed to the generator. */
    private int maxSources = 5;

    /**
     * Per-source character budget for the generation context. Retrieval already ranks the best documents first;
     * this caps the cost and latency of each answer for very long pages.
     */
    private int maxSourceChars = 6000;

    public String getOllamaUrl() { return ollamaUrl; }
    public void setOllamaUrl(String ollamaUrl) { this.ollamaUrl = ollamaUrl; }
    public String getOllamaModel() { return ollamaModel; }
    public void setOllamaModel(String ollamaModel) { this.ollamaModel = ollamaModel; }
    public int getOllamaTimeoutSeconds() { return ollamaTimeoutSeconds; }
    public void setOllamaTimeoutSeconds(int ollamaTimeoutSeconds) { this.ollamaTimeoutSeconds = ollamaTimeoutSeconds; }
    public String getProvider() { return provider; }
    public void setProvider(String provider) { this.provider = provider; }
    public String getModel() { return model; }
    public void setModel(String model) { this.model = model; }
    public String getEffort() { return effort; }
    public void setEffort(String effort) { this.effort = effort; }
    public int getMaxSources() { return maxSources; }
    public void setMaxSources(int maxSources) { this.maxSources = maxSources; }
    public int getMaxSourceChars() { return maxSourceChars; }
    public void setMaxSourceChars(int maxSourceChars) { this.maxSourceChars = maxSourceChars; }
}
