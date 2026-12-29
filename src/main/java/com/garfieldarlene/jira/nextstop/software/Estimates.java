package com.garfieldarlene.jira.nextstop.software;

import java.util.Map;

/**
 * Estimates of issues, in the unit a board uses.
 *
 * @param name what the board estimates in, such as "Story Points"; null if it only counts issues
 * @param values by issue id; issues without an estimate are left out
 */
public record Estimates(String name, Map<Long, Double> values) {

    /** For boards that do not estimate. */
    public static final Estimates NONE = new Estimates(null, Map.of());
}
