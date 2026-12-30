package com.garfieldarlene.jira.nextstop.transfer;

/**
 * Where to send issues.
 *
 * @param boardId  the board through which the sprint was chosen; only for a sprint
 * @param sprintId only for a sprint
 */
public record Destination(Kind kind, Long boardId, Long sprintId) {

    public static final Destination STAY = new Destination(Kind.STAY, null, null);

    /** STAY leaves the issues in the source sprint, so that a plan can make exceptions. */
    public enum Kind { SPRINT, BACKLOG, STAY }
}
