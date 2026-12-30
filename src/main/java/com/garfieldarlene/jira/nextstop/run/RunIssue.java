package com.garfieldarlene.jira.nextstop.run;

import com.garfieldarlene.jira.nextstop.transfer.IssueResult.Outcome;

/** What a run did with an issue. The summary is not stored but looked up for the user who asks. */
public record RunIssue(String key, String summary, Integer target, Outcome outcome, String message) {
}
