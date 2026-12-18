package com.searchforge.search.facet;

/** One selectable facet option with the number of matching results. */
public record FacetValue(String value, String label, long count, boolean selected) {}
