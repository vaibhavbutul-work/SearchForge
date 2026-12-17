package com.searchforge.feedback;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.searchforge.crawler.model.CrawledDocument;
import com.searchforge.crawler.repository.CrawledDocumentRepository;
import com.searchforge.indexer.service.IndexingEngine;
import com.searchforge.lifecycle.model.DocumentLifecycleStatus;
import com.searchforge.lifecycle.filter.ActiveDocumentFilter;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@Tag("integration")
@SpringBootTest(properties = "spring.datasource.url=jdbc:h2:mem:click_feedback_test;DB_CLOSE_DELAY=-1;MODE=PostgreSQL")
@AutoConfigureMockMvc
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
@DisplayName("Click feedback end to end: clicks reorder later searches")
class ClickFeedbackIntegrationTest {

    @Autowired private MockMvc mockMvc;
    @Autowired private CrawledDocumentRepository documentRepository;
    @Autowired private ClickEventRepository clickEventRepository;
    @Autowired private IndexingEngine indexingEngine;
    @Autowired private ActiveDocumentFilter activeDocumentFilter;

    private final ObjectMapper json = new ObjectMapper();

    private long index(String slug, String title, String text) {
        CrawledDocument saved = documentRepository.save(new CrawledDocument("https://feedback.example/" + slug,
                "feedback.example", title, text, "hash-" + slug, 200, Instant.now(), DocumentLifecycleStatus.ACTIVE, 1));
        activeDocumentFilter.markActive(saved.getId());
        indexingEngine.indexDocument(saved);
        return saved.getId();
    }

    private List<Long> search(String q) throws Exception {
        String body = mockMvc.perform(get("/api/v1/search").param("q", q).param("mode", "lexical").param("limit", "5"))
                .andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
        List<Long> ids = new ArrayList<>();
        for (JsonNode hit : json.readTree(body).get("results")) {
            ids.add(hit.get("docId").asLong());
        }
        return ids;
    }

    private void click(String q, long docId, int position, String ip) throws Exception {
        mockMvc.perform(post("/api/v1/feedback/click").contentType(MediaType.APPLICATION_JSON)
                        .with(r -> { r.setRemoteAddr(ip); return r; })
                        .content(json.writeValueAsString(new FeedbackController.ClickRequest(q, docId, position))))
                .andExpect(status().isAccepted());
    }

    @Test
    void clicksOnALowerResultMoveItUp() throws Exception {
        index("a", "Zebra stripes", "zebra zebra zebra zebra stripes camouflage savanna");
        index("b", "Zebra crossing", "zebra zebra zebra pedestrian crossing road safety");
        long target = index("c", "Zebra fish genetics", "zebra fish model organism genetics laboratory");

        List<Long> before = search("zebra");
        int startRank = before.indexOf(target) + 1;
        assertTrue(startRank >= 2, "target should start below the top: " + before);

        for (int user = 1; user <= 6; user++) {
            click("Zebra", target, startRank, "203.0.113." + user);
        }
        assertEquals(6, clickEventRepository.count());

        List<Long> after = search("zebra");
        assertEquals(target, after.get(0), "repeatedly clicked result should rise: " + after);

        String body = mockMvc.perform(get("/api/v1/search").param("q", "zebra").param("mode", "lexical"))
                .andReturn().getResponse().getContentAsString();
        assertTrue(json.readTree(body).get("results").get(0).get("clickBoost").asDouble() > 0);

        mockMvc.perform(post("/api/v1/feedback/click").contentType(MediaType.APPLICATION_JSON)
                        .content("{\"query\":\"zebra\",\"docId\":999999,\"position\":1}"))
                .andExpect(status().isNotFound());
        mockMvc.perform(post("/api/v1/feedback/click").contentType(MediaType.APPLICATION_JSON).content("{}"))
                .andExpect(status().isBadRequest());

        String stats = mockMvc.perform(get("/api/v1/feedback/stats")).andExpect(status().isOk())
                .andReturn().getResponse().getContentAsString();
        assertEquals(6, json.readTree(stats).get("totalClicks").asInt());
    }
}
