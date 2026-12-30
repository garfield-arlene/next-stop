package com.garfieldarlene.jira.nextstop.run;

import com.garfieldarlene.jira.nextstop.transfer.Target;

import java.time.Instant;
import java.util.List;

/**
 * A run as it is stored.
 *
 * @param scheduledFor null if a user ran it directly
 * @param finishedAt   null while it runs, or if Jira stopped before it finished
 * @param message      why it did not run or failed as a whole; null otherwise
 */
public record StoredRun(long id, long boardId, long sprintId, String sprintName, String userKey, Instant scheduledFor,
                        Instant startedAt, Instant finishedAt, RunStatus status, String message,
                        List<Target> targets, List<RunIssue> issues, long hiddenIssues) {
}
