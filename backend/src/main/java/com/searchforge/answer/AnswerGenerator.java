package com.searchforge.answer;

import java.util.List;

/**
 * Strategy for turning a query and its top retrieved documents into a cited answer.
 */
public interface AnswerGenerator {

    /** Short provider identifier exposed in API responses. */
    String name();

    /** Whether this generator can run in the current environment (e.g. credentials are configured). */
    boolean isAvailable();

    GeneratedAnswer generate(String query, List<AnswerSource> sources);
}
