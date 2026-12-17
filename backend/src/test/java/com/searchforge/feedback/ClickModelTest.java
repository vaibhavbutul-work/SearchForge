package com.searchforge.feedback;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.*;

@DisplayName("ClickModel position-debiased click statistics")
class ClickModelTest {

    private static final Instant T0 = Instant.parse("2026-01-01T00:00:00Z");

    @Test
    @DisplayName("Normalizes equivalent queries to the same key")
    void normalization() {
        assertEquals("cafe search", ClickModel.normalizeQuery("  Café   SEARCH!! "));
        assertEquals("c tutorial", ClickModel.normalizeQuery("C++ tutorial"));
        assertEquals("", ClickModel.normalizeQuery(null));
    }

    @Test
    @DisplayName("Inverse-propensity weights grow with rank and are capped")
    void inversePropensity() {
        ClickModel model = new ClickModel(new FeedbackProperties());
        assertEquals(1.0, model.clickWeight(1), 1e-9);
        assertEquals(5.0, model.clickWeight(5), 1e-9);
        assertEquals(10.0, model.clickWeight(50), 1e-9, "capped at max-click-weight");
        assertEquals(1.0, model.clickWeight(0), 1e-9, "invalid rank treated as 1");
    }

    @Test
    @DisplayName("Evidence halves after one half-life and accumulates across clicks")
    void decayAndAccumulation() {
        FeedbackProperties properties = new FeedbackProperties();
        properties.setHalfLifeDays(10);
        ClickModel model = new ClickModel(properties);

        model.record("q", 7L, 2, T0);
        assertEquals(2.0, model.evidence("q", T0).get(7L), 1e-9);
        assertEquals(1.0, model.evidence("q", T0.plus(Duration.ofDays(10))).get(7L), 1e-6);

        model.record("q", 7L, 1, T0.plus(Duration.ofDays(10)));
        assertEquals(2.0, model.evidence("q", T0.plus(Duration.ofDays(10))).get(7L), 1e-6);
        assertEquals(2, model.totalClicks());
        assertTrue(model.hasEvidence("q"));
        assertFalse(model.hasEvidence("other"));
    }

    @Test
    @DisplayName("Boost is confidence-scaled, monotonic and bounded by max-boost")
    void boundedBoost() {
        ClickModel model = new ClickModel(new FeedbackProperties());
        assertEquals(0.0, model.boost(0), 1e-9);
        assertEquals(1.0 / 9.0, model.boost(1), 1e-9); // 1.0 * 1 / (1 + 8)
        assertTrue(model.boost(10) > model.boost(3));
        assertTrue(model.boost(1_000_000) < 1.0);
    }
}
