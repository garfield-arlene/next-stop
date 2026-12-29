package com.garfieldarlene.jira.nextstop.transfer;

/**
 * What will happen, or has happened, to one issue.
 *
 * @param summary null, like status, for a requested issue that was not found in the sprint
 * @param message why the issue was skipped or failed; null otherwise
 */
public record IssueResult(String key, String summary, String status, Outcome outcome, String message) {

    /** The possible fates of an issue. NOT_SELECTED: it could have moved, but the user left it out. */
    public enum Outcome { READY, NOT_SELECTED, SKIPPED, MOVED, FAILED }
}
