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
    private final List<AnswerGenerator> generativeGenerators;
    private final AnswerGenerator extractiveGenerator;
    private final AnswerProperties properties;

    public AnswerService(HybridSearchService hybridSearchService,
                         CrawledDocumentRepository documentRepository,
                         AnswerGenerator generativeGenerator,
                         AnswerGenerator extractiveGenerator,
                         AnswerProperties properties) {
        this(hybridSearchService, documentRepository,
                generativeGenerator != null ? List.of(generativeGenerator) : List.of(), extractiveGenerator, properties);
    }

    /**
     * @param generativeGenerators LLM-backed generators in "auto" preference order; auto skips paid ones
     */
    public AnswerService(HybridSearchService hybridSearchService,
                         CrawledDocumentRepository documentRepository,
                         List<AnswerGenerator> generativeGenerators,
                         AnswerGenerator extractiveGenerator,
                         AnswerProperties properties) {
        this.hybridSearchService = hybridSearchService;
        this.documentRepository = documentRepository;
        this.generativeGenerators = List.copyOf(generativeGenerators);
        this.extractiveGenerator = extractiveGenerator;
        this.properties = properties;
    }

    public AnswerResult answer(String query, SearchMode mode, int maxSources) {
        return answer(query, mode, maxSources, com.searchforge.search.facet.SearchFilters.NONE);
    }

    /** Answers from the top results that pass the same site/recency filters as the result list. */
    public AnswerResult answer(String query, SearchMode mode, int maxSources,
                               com.searchforge.search.facet.SearchFilters filters) {
        long start = System.nanoTime();
        int limit = Math.max(1, Math.min(maxSources, 10));

        List<AnswerSource> sources = retrieve(query, mode, limit, filters);
        GeneratedAnswer answer = sources.isEmpty()
                ? GeneratedAnswer.empty(extractiveGenerator.name())
                : generate(query, sources);

        long latencyMs = (System.nanoTime() - start) / 1_000_000;
        return new AnswerResult(query, mode, answer, sources, latencyMs);
    }

    private GeneratedAnswer generate(String query, List<AnswerSource> sources) {
        AnswerGenerator generativeGenerator = selectGenerator();
        if (generativeGenerator == null) {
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

    /**
     * "extractive" never uses an LLM; a provider name selects that generator explicitly; "auto" picks the first
     * free generator that is currently available (e.g. a running local Ollama), so nothing paid is ever used
     * unless asked for by name.
     */
    private AnswerGenerator selectGenerator() {
        String provider = properties.getProvider() != null ? properties.getProvider().toLowerCase(Locale.ROOT).trim() : "auto";
        if (provider.equals("extractive")) {
            return null;
        }
        if (!provider.equals("auto")) {
            return generativeGenerators.stream().filter(g -> g.name().equalsIgnoreCase(provider)).findFirst().orElse(null);
        }
        return generativeGenerators.stream().filter(AnswerGenerator::isFree).filter(AnswerGenerator::isAvailable)
                .findFirst().orElse(null);
    }

    /** Name of the generator "auto"/configured selection would use right now. */
    public String activeProvider() {
        AnswerGenerator generator = selectGenerator();
        return generator != null ? generator.name() : extractiveGenerator.name();
    }

    private List<AnswerSource> retrieve(String query, SearchMode mode, int limit,
                                        com.searchforge.search.facet.SearchFilters filters) {
        boolean filtered = filters != null && filters.isActive();
        HybridSearchResult result = hybridSearchService.search(query, mode, filtered ? Math.max(limit, 200) : limit);
        List<HybridCandidate> candidates = result != null ? result.candidates() : List.of();
        if (candidates.isEmpty()) {
            return List.of();
        }

        List<Long> ids = candidates.stream().map(HybridCandidate::docId).toList();
        Map<Long, CrawledDocument> documents = documentRepository.findAllById(ids).stream()
                .collect(Collectors.toMap(CrawledDocument::getId, Function.identity(), (a, b) -> a));
        if (filtered) {
            candidates = new com.searchforge.search.facet.FacetService()
                    .apply(result, documents, filters, false, java.time.Instant.now()).result().candidates();
            candidates = candidates.subList(0, Math.min(limit, candidates.size()));
        }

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
