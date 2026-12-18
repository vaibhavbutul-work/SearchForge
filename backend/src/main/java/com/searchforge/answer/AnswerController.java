package com.searchforge.answer;

import com.searchforge.search.hybrid.SearchMode;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * GET /api/v1/search/answer?q={query}&mode={lexical|semantic|hybrid}&sources={1-10}
 *
 * Returns a concise answer synthesized from the top retrieved documents, with inline [n] markers and the exact
 * supporting quote for each citation.
 */
@RestController
@RequestMapping("/api/v1/search/answer")
public class AnswerController {

    public static final int MAX_QUERY_LENGTH = 500;
    public static final int MAX_SOURCES = 10;

    private final ObjectProvider<AnswerService> answerService;
    private final AnswerProperties properties;

    public AnswerController(ObjectProvider<AnswerService> answerService, AnswerProperties properties) {
        this.answerService = answerService;
        this.properties = properties;
    }

    @GetMapping
    public ResponseEntity<?> answer(
            @RequestParam(name = "q", required = false) String query,
            @RequestParam(name = "mode", defaultValue = "hybrid") String modeStr,
            @RequestParam(name = "sources", required = false) Integer sources,
            @RequestParam(name = "domain", required = false) java.util.List<String> domains,
            @RequestParam(name = "maxAgeDays", required = false) Integer maxAgeDays) {

        if (query == null || query.isBlank()) {
            return ResponseEntity.badRequest().body(Map.of("error", "Query parameter 'q' is required"));
        }
        if (query.length() > MAX_QUERY_LENGTH) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Query exceeds maximum length of " + MAX_QUERY_LENGTH + " characters"));
        }
        int sourceCount = sources != null ? sources : properties.getMaxSources();
        if (sourceCount < 1 || sourceCount > MAX_SOURCES) {
            return ResponseEntity.badRequest().body(Map.of(
                    "error", "Parameter 'sources' must be between 1 and " + MAX_SOURCES));
        }

        SearchMode mode;
        try {
            mode = SearchMode.fromString(modeStr);
        } catch (IllegalArgumentException ex) {
            return ResponseEntity.badRequest().body(Map.of("error", ex.getMessage()));
        }

        AnswerService service = answerService.getIfAvailable();
        if (service == null) {
            return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE)
                    .body(Map.of("error", "Answer generation is not configured in this profile"));
        }

        AnswerService.AnswerResult result = service.answer(query.trim(), mode, sourceCount,
                com.searchforge.search.facet.SearchFilters.of(domains, maxAgeDays));
        return ResponseEntity.ok(toResponse(result));
    }

    private Map<String, Object> toResponse(AnswerService.AnswerResult result) {
        GeneratedAnswer answer = result.answer();
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("query", result.query());
        body.put("mode", result.mode().name().toLowerCase());
        body.put("answer", answer.answer());
        body.put("hasAnswer", answer.answer() != null && !answer.answer().isBlank());
        body.put("provider", answer.provider());
        body.put("model", answer.model());
        body.put("fallback", answer.fallback());
        body.put("fallbackReason", answer.fallbackReason());
        body.put("citations", answer.citations());
        List<Map<String, Object>> sources = result.sources().stream().map(source -> {
            Map<String, Object> entry = new LinkedHashMap<>();
            entry.put("index", source.index());
            entry.put("docId", source.docId());
            entry.put("title", source.title());
            entry.put("url", source.url());
            return entry;
        }).toList();
        body.put("sources", sources);
        body.put("latencyMs", result.latencyMs());
        return body;
    }
}
