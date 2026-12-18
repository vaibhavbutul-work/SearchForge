package com.searchforge.search.facet;

import java.util.Collection;
import java.util.LinkedHashSet;
import java.util.Locale;
import java.util.Set;

/**
 * Result filters: any of the given domains (empty = all), and pages crawled within the last N days (null = any).
 */
public record SearchFilters(Set<String> domains, Integer maxAgeDays) {

    public static final SearchFilters NONE = new SearchFilters(Set.of(), null);

    public SearchFilters {
        domains = domains == null ? Set.of() : Set.copyOf(domains);
        if (maxAgeDays != null && maxAgeDays <= 0) {
            maxAgeDays = null;
        }
    }

    public static SearchFilters of(Collection<String> domains, Integer maxAgeDays) {
        Set<String> normalized = new LinkedHashSet<>();
        if (domains != null) {
            for (String d : domains) {
                if (d == null) continue;
                for (String part : d.split(",")) {
                    String value = part.trim().toLowerCase(Locale.ROOT);
                    if (!value.isEmpty() && value.length() <= 255) {
                        normalized.add(value);
                    }
                }
            }
        }
        return new SearchFilters(normalized, maxAgeDays);
    }

    public boolean isActive() {
        return !domains.isEmpty() || maxAgeDays != null;
    }
}
