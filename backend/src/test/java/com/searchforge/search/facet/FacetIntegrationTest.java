package com.searchforge.search.facet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.indexer.service.IndexingEngine;
import com.searchforge.lifecycle.filter.ActiveDocumentFilter;
import com.searchforge.lifecycle.model.DocumentLifecycleStatus;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:facet_test;DB_CLOSE_DELAY=-1;MODE=PostgreSQL")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("Search filters and facets end to end")
class FacetIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private CrawledDocumentRepository repository;
    @Autowired private IndexingEngine indexingEngine;
    @Autowired private ActiveDocumentFilter activeDocumentFilter;

    private void index(String domain, String slug, int ageDays) {
        CrawledDocument saved = repository.save(new CrawledDocument("https://" + domain + "/" + slug, domain,
                "Quantum " + slug, "quantum computing qubits entanglement " + slug, "h-" + domain + slug, 200,
                Instant.now().minus(Duration.ofDays(ageDays)), DocumentLifecycleStatus.ACTIVE, 1));
        activeDocumentFilter.markActive(saved.getId());
        indexingEngine.indexDocument(saved);
    }

    @Test
    void filtersAndFacets() throws Exception {
        index("physics.example", "one", 1);
        index("physics.example", "two", 100);
        index("news.example", "three", 2);

        ObjectMapper json = new ObjectMapper();
        JsonNode all = json.readTree(mockMvc.perform(get("/api/v1/search").param("q", "quantum")
                .param("mode", "lexical").param("facets", "true")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString());
        assertEquals(3, all.get("results").size());
        assertEquals("physics.example", all.get("facets").get("domain").get(0).get("value").asText());
        assertEquals(2, all.get("facets").get("domain").get(0).get("count").asInt());

        JsonNode filtered = json.readTree(mockMvc.perform(get("/api/v1/search").param("q", "quantum")
                .param("mode", "lexical").param("domain", "physics.example").param("maxAgeDays", "30"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
        assertEquals(1, filtered.get("results").size());
        assertEquals(1, filtered.get("totalHits").asInt());
        assertTrue(filtered.get("results").get(0).get("url").asText().endsWith("/one"));
        assertNull(filtered.get("facets"), "facets are only returned when requested");
    }
}
