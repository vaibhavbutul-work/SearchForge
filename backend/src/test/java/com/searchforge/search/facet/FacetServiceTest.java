package com.searchforge.search.facet;

import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.search.hybrid.HybridCandidate;
import com.searchforge.search.hybrid.HybridSearchResult;
import com.searchforge.search.hybrid.SearchMode;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@DisplayName("Facet counting and filtering")
class FacetServiceTest {

    private static final Instant NOW = Instant.parse("2026-06-01T00:00:00Z");
    private final Map<Long, CrawledDocument> docs = new HashMap<>();
    private HybridSearchResult pool;

    {
        // id -> (domain, age in days)
        Object[][] spec = {{1L, "a.com", 0}, {2L, "a.com", 10}, {3L, "b.org", 3}, {4L, "b.org", 400}, {5L, "c.net", 20}};
        List<HybridCandidate> candidates = new ArrayList<>();
        for (Object[] row : spec) {
            long id = (Long) row[0];
            CrawledDocument doc = mock(CrawledDocument.class);
            when(doc.getId()).thenReturn(id);
            when(doc.getDomain()).thenReturn((String) row[1]);
            when(doc.getCrawledAt()).thenReturn(NOW.minus(Duration.ofDays((Integer) row[2])));
            docs.put(id, doc);
            candidates.add(new HybridCandidate(id, 1.0 / id, (int) id, null, null, null, null, null, List.of(), Map.of()));
        }
        pool = HybridSearchResult.of("q", SearchMode.HYBRID, candidates);
    }

    private static List<Long> ids(HybridSearchResult r) {
        return r.candidates().stream().map(HybridCandidate::docId).toList();
    }

    private static long count(List<FacetValue> values, String value) {
        return values.stream().filter(v -> v.value().equals(value)).findFirst().orElseThrow().count();
    }

    @Test
    @DisplayName("No filters: result untouched, facets count the whole pool")
    void countsWithoutFilters() {
        FacetService.FacetedResult out = new FacetService().apply(pool, docs, SearchFilters.NONE, true, NOW);
        assertSame(pool, out.result());
        assertEquals(2, count(out.facets().get("domain"), "a.com"));
        assertEquals(5, count(out.facets().get("age"), ""));
        assertEquals(1, count(out.facets().get("age"), "1"));
        assertEquals(2, count(out.facets().get("age"), "7"));
        assertEquals(4, count(out.facets().get("age"), "30"));
    }

    @Test
    @DisplayName("Filters keep order, renumber ranks, and facets exclude their own filter")
    void multiSelectSemantics() {
        SearchFilters filters = SearchFilters.of(List.of("B.org, c.net"), 30);
        FacetService.FacetedResult out = new FacetService().apply(pool, docs, filters, true, NOW);

        assertEquals(List.of(3L, 5L), ids(out.result()));
        assertEquals(List.of(1, 2), out.result().candidates().stream().map(HybridCandidate::rank).toList());
        assertEquals(2, out.result().totalHits());

        List<FacetValue> domain = out.facets().get("domain");
        assertEquals(2, count(domain, "a.com"), "domain counts ignore the domain filter but apply the age filter");
        assertEquals(1, count(domain, "b.org"));
        assertTrue(domain.stream().filter(FacetValue::selected).map(FacetValue::value).toList().containsAll(Set.of("b.org", "c.net")));
        assertEquals(3, count(out.facets().get("age"), ""), "age counts apply the domain filter");
        assertTrue(out.facets().get("age").stream().anyMatch(v -> v.value().equals("30") && v.selected()));
    }

    @Test
    @DisplayName("Filter parsing normalizes and ignores invalid input")
    void parsing() {
        SearchFilters f = SearchFilters.of(List.of(" A.com ", "", "b.org,a.com"), -5);
        assertEquals(Set.of("a.com", "b.org"), f.domains());
        assertNull(f.maxAgeDays());
        assertFalse(SearchFilters.of(null, null).isActive());
    }
}
