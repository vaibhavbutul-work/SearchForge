package com.searchforge.feedback;

import com.searchforge.security.ratelimit.RateLimiterRegistry;
import jakarta.servlet.http.HttpServletRequest;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.Map;

/**
 * Collects result clicks. The search UI sends one beacon per click: the query, the document and the rank it was
 * shown at. Public but rate-limited like search, and deduplicated per client.
 */
@RestController
@RequestMapping("/api/v1/feedback")
public class FeedbackController {

    public record ClickRequest(String query, Long docId, Integer position) {}

    private final ClickFeedbackService feedbackService;
    private RateLimiterRegistry rateLimiterRegistry;

    public FeedbackController(ClickFeedbackService feedbackService) {
        this.feedbackService = feedbackService;
    }

    @Autowired(required = false)
    public void setRateLimiterRegistry(RateLimiterRegistry rateLimiterRegistry) {
        this.rateLimiterRegistry = rateLimiterRegistry;
    }

    @PostMapping("/click")
    public ResponseEntity<Map<String, String>> click(@RequestBody(required = false) ClickRequest body,
                                                     HttpServletRequest request) {
        if (body == null || body.query() == null || body.docId() == null || body.position() == null
                || body.query().length() > 1000) {
            return ResponseEntity.badRequest().body(Map.of("status", "INVALID",
                    "message", "Expected JSON {query, docId, position}"));
        }
        String clientId = rateLimiterRegistry != null ? rateLimiterRegistry.resolveClientIp(request) : request.getRemoteAddr();
        ClickFeedbackService.RecordResult result =
                feedbackService.recordClick(body.query(), body.docId(), body.position(), clientId);
        HttpStatus status = switch (result) {
            case RECORDED, DUPLICATE, DISABLED -> HttpStatus.ACCEPTED;
            case UNKNOWN_DOCUMENT -> HttpStatus.NOT_FOUND;
            case INVALID -> HttpStatus.BAD_REQUEST;
        };
        return ResponseEntity.status(status).body(Map.of("status", result.name()));
    }

    @GetMapping("/stats")
    public ClickFeedbackService.FeedbackStats stats() {
        return feedbackService.stats();
    }
}
