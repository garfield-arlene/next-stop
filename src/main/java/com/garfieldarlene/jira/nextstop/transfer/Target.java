package com.garfieldarlene.jira.nextstop.transfer;

/**
 * A destination in a report.
 *
 * @param name    the sprint's name; null for the backlog, and for a sprint that cannot be used
 * @param problem why nothing can be moved there; null if it can be used
 */
public record Target(Destination.Kind kind, Long boardId, Long sprintId, String name, String problem) {
}
