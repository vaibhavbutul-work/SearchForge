package com.searchforge.answer;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuration for cited answer generation (retrieval-augmented generation).
 */
@ConfigurationProperties(prefix = "searchforge.answer")
public class AnswerProperties {

    /** "auto" (Claude when credentials are present, otherwise extractive), "claude", or "extractive". */
    private String provider = "auto";

    /** Claude model used for generative answers. */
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
