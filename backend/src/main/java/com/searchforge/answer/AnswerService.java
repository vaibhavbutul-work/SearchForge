package com.searchforge.answer;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;
import com.searchforge.search.hybrid.HybridSearchService;
import com.searchforge.search.hybrid.SearchMode;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Function;
import java.util.stream.Collectors;

/**
 * Retrieval-augmented answer pipeline: retrieve the top documents with the existing lexical / semantic / hybrid
 * engine, then synthesize a cited answer. Generative failures (missing credentials, network errors, refusals)
 * degrade to the offline extractive generator so the endpoint always returns a grounded answer when sources exist.
 */
public class AnswerService {

    private static final Logger log = LoggerFactory.getLogger(AnswerService.class);

    public record AnswerResult(
            String query,
            SearchMode mode,
            GeneratedAnswer answer,
            List<AnswerSource> sources,
            long latencyMs
    ) {}

    private final HybridSearchService hybridSearchService;
    private final CrawledDocumentRepository documentRepository;
    private final AnswerGenerator generativeGenerator;
    private final AnswerGenerator extractiveGenerator;
    private final AnswerProperties properties;

    public AnswerService(HybridSearchService hybridSearchService,
                         CrawledDocumentRepository documentRepository,
                         AnswerGenerator generativeGenerator,
                         AnswerGenerator extractiveGenerator,
                         AnswerProperties properties) {
        this.hybridSearchService = hybridSearchService;
        this.documentRepository = documentRepository;
        this.generativeGenerator = generativeGenerator;
        this.extractiveGenerator = extractiveGenerator;
        this.properties = properties;
    }

    public AnswerResult answer(String query, SearchMode mode, int maxSources) {
        long start = System.nanoTime();
        int limit = Math.max(1, Math.min(maxSources, 10));

        List<AnswerSource> sources = retrieve(query, mode, limit);
        GeneratedAnswer answer = sources.isEmpty()
                ? GeneratedAnswer.empty(extractiveGenerator.name())
                : generate(query, sources);

        long latencyMs = (System.nanoTime() - start) / 1_000_000;
        return new AnswerResult(query, mode, answer, sources, latencyMs);
    }

    private GeneratedAnswer generate(String query, List<AnswerSource> sources) {
        String provider = properties.getProvider() != null ? properties.getProvider().toLowerCase(Locale.ROOT) : "auto";
        boolean useGenerative = generativeGenerator != null && switch (provider) {
            case "claude" -> true;
            case "extractive" -> false;
            default -> generativeGenerator.isAvailable();
        };

        if (!useGenerative) {
            return extractiveGenerator.generate(query, sources);
        }

        try {
            GeneratedAnswer generated = generativeGenerator.generate(query, sources);
            if (generated.answer() != null && !generated.answer().isBlank()) {
                return generated;
            }
            return extractiveGenerator.generate(query, sources).asFallback("Generative answer was empty");
        } catch (RuntimeException ex) {
            log.warn("Generative answer failed for query '{}': {}. Falling back to extractive answer.", query, ex.getMessage());
            return extractiveGenerator.generate(query, sources)
                    .asFallback("Generative answer unavailable: " + ex.getClass().getSimpleName());
        }
    }

    private List<AnswerSource> retrieve(String query, SearchMode mode, int limit) {
        HybridSearchResult result = hybridSearchService.search(query, mode, limit);
        List<HybridCandidate> candidates = result != null ? result.candidates() : List.of();
        if (candidates.isEmpty()) {
            return List.of();
        }

        List<Long> ids = candidates.stream().map(HybridCandidate::docId).toList();
        Map<Long, CrawledDocument> documents = documentRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(CrawledDocument::getId, Function.identity(), (a, b) -> a));

        List<AnswerSource> sources = new ArrayList<>();
        for (HybridCandidate candidate : candidates) {
            CrawledDocument doc = documents.get(candidate.docId());
            if (doc == null || doc.getCleanText() == null || doc.getCleanText().isBlank()) {
                continue;
            }
            sources.add(new AnswerSource(sources.size() + 1, doc.getId(), doc.getTitle(), doc.getUrl(), doc.getCleanText()));
        }
        return sources;
    }
}
