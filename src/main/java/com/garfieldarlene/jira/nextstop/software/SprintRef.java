package com.garfieldarlene.jira.nextstop.software;

/**
 * A sprint, as far as Next Stop needs to know it.
 *
 * @param endDate     planned end in ISO 8601, or null when the sprint has none
 * @param autoManaged whether Jira starts and closes the sprint by itself
 */
public record SprintRef(long id, String name, State state, String endDate, boolean autoManaged) {

    /** The life cycle states of a Jira sprint. */
    public enum State { FUTURE, ACTIVE, CLOSED }
}
