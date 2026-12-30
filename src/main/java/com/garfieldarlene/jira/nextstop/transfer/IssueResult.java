package com.garfieldarlene.jira.nextstop.transfer;

/**
 * What will happen, or has happened, to one issue.
 *
 * @param summary null, like status and priority, for a requested issue that was not found in the sprint
 * @param priority null also if the project does not use priorities
 * @param priorityOrder position in Jira's list of priorities, most important first; null without a priority
 * @param estimate in the unit of the source board; null if there is none
 * @param target position of the destination in the report's targets; null if the issue is meant to stay
 * @param message why the issue was skipped or failed; null otherwise
 */
public record IssueResult(String key, String summary, String status, String priority, Long priorityOrder, Double estimate,
                          Integer target, Outcome outcome, String message) {

    IssueResult with(Outcome newOutcome, String newMessage) {
        return new IssueResult(key, summary, status, priority, priorityOrder, estimate, target, newOutcome, newMessage);
    }

    /** The possible fates of an issue. STAYS: the plan leaves it in the sprint. SKIPPED: it cannot be moved. */
    public enum Outcome { READY, STAYS, SKIPPED, MOVED, FAILED }
}
