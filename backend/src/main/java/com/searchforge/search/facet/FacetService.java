package com.searchforge.search.facet;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Filters a retrieved candidate pool and counts facets over it.
 *
 * Facets follow the usual multi-select convention: each facet's counts apply every other active filter but not
 * its own, so selecting one domain still shows how many results the other domains would add.
 */
public class FacetService {

    public static final String DOMAIN = "domain";
    public static final String AGE = "age";
    static final int MAX_DOMAIN_VALUES = 15;

    private static final int[] AGE_BUCKETS = {1, 7, 30, 365};

    public record FacetedResult(HybridSearchResult result, Map<String, List<FacetValue>> facets) {}

    public FacetedResult apply(HybridSearchResult pool, Map<Long, CrawledDocument> documents, SearchFilters filters,
                               boolean computeFacets, Instant now) {
        List<HybridCandidate> kept = new ArrayList<>();
        for (HybridCandidate c : pool.candidates()) {
            CrawledDocument doc = documents.get(c.docId());
            if (matchesDomain(doc, filters) && matchesAge(doc, filters, now)) {
                kept.add(c);
            }
        }

        HybridSearchResult result = pool;
        if (filters.isActive()) {
            List<HybridCandidate> renumbered = new ArrayList<>(kept.size());
            for (int i = 0; i < kept.size(); i++) {
                HybridCandidate c = kept.get(i);
                renumbered.add(new HybridCandidate(c.docId(), c.score(), i + 1, c.bm25Score(), c.semanticScore(),
                        c.bm25Rank(), c.semanticRank(), c.rrfScore(), c.matchedTerms(), c.termScores()));
            }
            result = new HybridSearchResult(pool.query(), pool.requestedMode(), pool.effectiveMode(), pool.fallback(),
                    pool.fallbackReason(), renumbered, renumbered.size());
        }

        Map<String, List<FacetValue>> facets = null;
        if (computeFacets) {
            facets = new LinkedHashMap<>();
            facets.put(DOMAIN, domainFacet(pool, documents, filters, now));
            facets.put(AGE, ageFacet(pool, documents, filters, now));
        }
        return new FacetedResult(result, facets);
    }

    private List<FacetValue> domainFacet(HybridSearchResult pool, Map<Long, CrawledDocument> documents,
                                         SearchFilters filters, Instant now) {
        Map<String, Long> counts = new HashMap<>();
        for (HybridCandidate c : pool.candidates()) {
            CrawledDocument doc = documents.get(c.docId());
            if (doc != null && matchesAge(doc, filters, now)) {
                counts.merge(domainOf(doc), 1L, Long::sum);
            }
        }
        // Selected domains always appear, even when the age filter leaves them empty
        filters.domains().forEach(d -> counts.putIfAbsent(d, 0L));
        List<FacetValue> values = new ArrayList<>();
        counts.entrySet().stream()
                .filter(e -> !e.getKey().isEmpty())
                .sorted(Map.Entry.<String, Long>comparingByValue().reversed().thenComparing(Map.Entry.comparingByKey()))
                .limit(MAX_DOMAIN_VALUES)
                .forEach(e -> values.add(new FacetValue(e.getKey(), e.getKey(), e.getValue(), filters.domains().contains(e.getKey()))));
        filters.domains().stream().filter(d -> values.stream().noneMatch(v -> v.value().equals(d)))
                .forEach(d -> values.add(new FacetValue(d, d, counts.getOrDefault(d, 0L), true)));
        values.sort(Comparator.comparing(FacetValue::selected).reversed().thenComparing(Comparator.comparingLong(FacetValue::count).reversed()));
        return values;
    }

    private List<FacetValue> ageFacet(HybridSearchResult pool, Map<Long, CrawledDocument> documents,
                                      SearchFilters filters, Instant now) {
        long[] counts = new long[AGE_BUCKETS.length];
        long any = 0;
        for (HybridCandidate c : pool.candidates()) {
            CrawledDocument doc = documents.get(c.docId());
            if (doc == null || !matchesDomain(doc, filters)) {
                continue;
            }
            any++;
            Instant crawledAt = doc.getCrawledAt();
            if (crawledAt == null) {
                continue;
            }
            long ageDays = Duration.between(crawledAt, now).toDays();
            for (int i = 0; i < AGE_BUCKETS.length; i++) {
                if (ageDays < AGE_BUCKETS[i]) {
                    counts[i]++;
                }
            }
        }
        List<FacetValue> values = new ArrayList<>();
        values.add(new FacetValue("", "Any time", any, filters.maxAgeDays() == null));
        String[] labels = {"Past day", "Past week", "Past month", "Past year"};
        for (int i = 0; i < AGE_BUCKETS.length; i++) {
            values.add(new FacetValue(String.valueOf(AGE_BUCKETS[i]), labels[i], counts[i],
                    filters.maxAgeDays() != null && filters.maxAgeDays() == AGE_BUCKETS[i]));
        }
        return values;
    }

    private static boolean matchesDomain(CrawledDocument doc, SearchFilters filters) {
        return filters.domains().isEmpty() || (doc != null && filters.domains().contains(domainOf(doc)));
    }

    private static boolean matchesAge(CrawledDocument doc, SearchFilters filters, Instant now) {
        if (filters.maxAgeDays() == null) {
            return true;
        }
        return doc != null && doc.getCrawledAt() != null
                && Duration.between(doc.getCrawledAt(), now).toDays() < filters.maxAgeDays();
    }

    static String domainOf(CrawledDocument doc) {
        return doc.getDomain() == null ? "" : doc.getDomain().trim().toLowerCase(Locale.ROOT);
    }
}
