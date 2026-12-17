package com.searchforge.answer;

import java.util.List;

/**
 * A natural-language answer synthesized from retrieved sources.
 *
 * @param answer         answer text with inline [n] citation markers
 * @param citations      supporting passages, one per (source, quote) pair
 * @param provider       generator that produced the answer ("claude" or "extractive")
 * @param model          model id for generative providers, null for extractive
 * @param fallback       true if the preferred generator failed and a fallback produced this answer
 * @param fallbackReason why the fallback happened, null otherwise
 */
public record GeneratedAnswer(
        String answer,
        List<AnswerCitation> citations,
        String provider,
        String model,
        boolean fallback,
        String fallbackReason
) {
    public static GeneratedAnswer empty(String provider) {
        return new GeneratedAnswer("", List.of(), provider, null, false, null);
    }

    public GeneratedAnswer asFallback(String reason) {
        return new GeneratedAnswer(answer, citations, provider, model, true, reason);
    }
}
