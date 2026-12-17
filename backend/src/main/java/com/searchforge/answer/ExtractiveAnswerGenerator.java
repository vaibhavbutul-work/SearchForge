package com.searchforge.answer;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Offline, zero-dependency answer generator.
 *
 * Splits the top sources into sentences, scores each sentence by how many distinct query terms it covers
 * (with a bonus for sentences from higher-ranked sources and for early position in the document), and
 * stitches the best few into an answer where every sentence carries its [n] source marker.
 * Every claim in the answer is therefore a verbatim, citable quote.
 */
public class ExtractiveAnswerGenerator implements AnswerGenerator {

    public static final String NAME = "extractive";

    private static final Pattern SENTENCE_SPLIT = Pattern.compile("(?<=[.!?])\\s+(?=[A-Z0-9\"'(])");
    private static final Pattern NON_WORD = Pattern.compile("[^a-z0-9]+");
    private static final Set<String> STOP_WORDS = Set.of(
            "a", "an", "the", "is", "are", "was", "were", "be", "been", "of", "in", "on", "at", "to", "for",
            "and", "or", "not", "with", "by", "from", "as", "it", "its", "this", "that", "these", "those",
            "what", "which", "who", "whom", "how", "why", "when", "where", "do", "does", "did", "can", "could",
            "should", "would", "will", "i", "you", "we", "they", "me", "my", "about", "into", "than", "then");

    private static final int MAX_SENTENCES = 3;
    private static final int MAX_PER_SOURCE = 2;
    private static final int MIN_SENTENCE_CHARS = 25;
    private static final int MAX_SENTENCE_CHARS = 400;
    private static final double MIN_RELATIVE_COVERAGE = 0.6;

    private record Candidate(AnswerSource source, String sentence, double score, double coverage, int position) {}

    @Override
    public String name() {
        return NAME;
    }

    @Override
    public boolean isAvailable() {
        return true;
    }

    @Override
    public GeneratedAnswer generate(String query, List<AnswerSource> sources) {
        Set<String> queryTerms = terms(query);
        if (queryTerms.isEmpty() || sources == null || sources.isEmpty()) {
            return GeneratedAnswer.empty(NAME);
        }

        List<Candidate> candidates = new ArrayList<>();
        for (AnswerSource source : sources) {
            if (source.text() == null || source.text().isBlank()) {
                continue;
            }
            String[] sentences = SENTENCE_SPLIT.split(source.text().replaceAll("\\s+", " ").trim());
            for (int i = 0; i < sentences.length; i++) {
                String sentence = sentences[i].trim();
                if (sentence.length() < MIN_SENTENCE_CHARS || sentence.length() > MAX_SENTENCE_CHARS) {
                    continue;
                }
                Set<String> sentenceTerms = terms(sentence);
                long covered = queryTerms.stream().filter(sentenceTerms::contains).count();
                if (covered == 0) {
                    continue;
                }
                double coverage = (double) covered / queryTerms.size();
                double rankPrior = 1.0 / (1.0 + 0.25 * (source.index() - 1));
                double positionPrior = 1.0 / (1.0 + 0.05 * i);
                candidates.add(new Candidate(source, sentence, coverage * 0.7 + rankPrior * 0.2 + positionPrior * 0.1, coverage, i));
            }
        }

        if (candidates.isEmpty()) {
            return GeneratedAnswer.empty(NAME);
        }

        candidates.sort(Comparator.comparingDouble(Candidate::score).reversed()
                .thenComparingInt(c -> c.source().index())
                .thenComparingInt(Candidate::position));

        // Sentences from lower-ranked sources must cover a comparable share of the query to be included,
        // so a single incidental term match (e.g. "machine" for "machine learning") does not pad the answer.
        double bestCoverage = candidates.stream().mapToDouble(Candidate::coverage).max().orElse(0.0);

        List<Candidate> chosen = new ArrayList<>();
        Map<Integer, Integer> perSource = new HashMap<>();
        Set<String> seen = new LinkedHashSet<>();
        for (Candidate candidate : candidates) {
            if (chosen.size() >= MAX_SENTENCES) {
                break;
            }
            if (candidate.source().index() > 1 && candidate.coverage() < bestCoverage * MIN_RELATIVE_COVERAGE) {
                continue;
            }
            int used = perSource.getOrDefault(candidate.source().index(), 0);
            if (used >= MAX_PER_SOURCE || !seen.add(candidate.sentence().toLowerCase(Locale.ROOT))) {
                continue;
            }
            perSource.put(candidate.source().index(), used + 1);
            chosen.add(candidate);
        }

        StringBuilder answer = new StringBuilder();
        List<AnswerCitation> citations = new ArrayList<>();
        for (Candidate candidate : chosen) {
            if (!answer.isEmpty()) {
                answer.append(' ');
            }
            answer.append(candidate.sentence()).append(" [").append(candidate.source().index()).append(']');
            AnswerSource source = candidate.source();
            citations.add(new AnswerCitation(source.index(), source.docId(), source.title(), source.url(), candidate.sentence()));
        }
        return new GeneratedAnswer(answer.toString(), citations, NAME, null, false, null);
    }

    static Set<String> terms(String text) {
        Set<String> result = new LinkedHashSet<>();
        if (text == null) {
            return result;
        }
        for (String token : NON_WORD.split(text.toLowerCase(Locale.ROOT))) {
            if (token.length() > 1 && !STOP_WORDS.contains(token)) {
                result.add(stem(token));
            }
        }
        return result;
    }

    /** Light suffix stripping so "crawlers"/"crawling"/"crawled" match "crawl". */
    private static String stem(String token) {
        for (String suffix : new String[]{"ing", "ed", "es", "s"}) {
            if (token.length() > suffix.length() + 2 && token.endsWith(suffix)) {
                return token.substring(0, token.length() - suffix.length());
            }
        }
        return token;
    }
}
