package com.searchforge.feedback;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Tuning for learning from result clicks ({@code search.feedback.*}).
 */
@ConfigurationProperties(prefix = "search.feedback")
public class FeedbackProperties {

    /** Record clicks and apply the learned boost. */
    private boolean enabled = true;

    /** Position-bias exponent eta: a click at rank r is assumed seen with probability (1/r)^eta. */
    private double propensityExponent = 1.0;

    /** Cap on a single click's inverse-propensity weight, so one deep click cannot dominate. */
    private double maxClickWeight = 10.0;

    /** Clicks lose half their weight every this many days. */
    private double halfLifeDays = 30.0;

    /** Pseudo-count m in confidence = w / (w + m); more evidence is needed before a doc moves. */
    private double priorStrength = 8.0;

    /**
     * Largest boost added to a result's rank-discount score of 1/log2(rank + 1) (rank 1 = 1.0, rank 3 = 0.5).
     * At 1.0, strong enough evidence can lift any shown result to the top; one click never can.
     */
    private double maxBoost = 1.0;

    /** Clicks older than this are not loaded at startup. */
    private int lookbackDays = 90;

    /** Repeat clicks by one client on the same (query, doc) within this window count once. */
    private int dedupeWindowMinutes = 60;

    public boolean isEnabled() { return enabled; }
    public void setEnabled(boolean enabled) { this.enabled = enabled; }
    public double getPropensityExponent() { return propensityExponent; }
    public void setPropensityExponent(double propensityExponent) { this.propensityExponent = propensityExponent; }
    public double getMaxClickWeight() { return maxClickWeight; }
    public void setMaxClickWeight(double maxClickWeight) { this.maxClickWeight = maxClickWeight; }
    public double getHalfLifeDays() { return halfLifeDays; }
    public void setHalfLifeDays(double halfLifeDays) { this.halfLifeDays = halfLifeDays; }
    public double getPriorStrength() { return priorStrength; }
    public void setPriorStrength(double priorStrength) { this.priorStrength = priorStrength; }
    public double getMaxBoost() { return maxBoost; }
    public void setMaxBoost(double maxBoost) { this.maxBoost = maxBoost; }
    public int getLookbackDays() { return lookbackDays; }
    public void setLookbackDays(int lookbackDays) { this.lookbackDays = lookbackDays; }
    public int getDedupeWindowMinutes() { return dedupeWindowMinutes; }
    public void setDedupeWindowMinutes(int dedupeWindowMinutes) { this.dedupeWindowMinutes = dedupeWindowMinutes; }
}
