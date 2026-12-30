package com.garfieldarlene.jira.nextstop.run;

import com.garfieldarlene.jira.nextstop.transfer.Target;

import java.util.List;

/**
 * A run as shown to users. Times are in ISO 8601.
 *
 * @param user         display name of the user on whose behalf it ran
 * @param notMoved     issues that should have moved but did not
 * @param issues       null in a list of runs
 * @param hiddenIssues issues of this run that the user cannot see, or that were hidden from the run; 0 in a list
 */
public record Run(long id, long sprintId, String sprintName, String user, String scheduledFor, String startedAt,
                  String finishedAt, RunStatus status, String message, long moved, long notMoved,
                  List<Target> targets, List<RunIssue> issues, long hiddenIssues) {
}
