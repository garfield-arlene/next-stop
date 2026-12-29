package com.garfieldarlene.jira.nextstop.transfer;

import com.garfieldarlene.jira.nextstop.software.SprintRef;

import java.util.List;

/**
 * The result of a preview or a run.
 *
 * @param estimateName what the source board estimates in; null if it does not estimate
 * @param hiddenIssues incomplete issues the user cannot see; only their number is ever disclosed
 */
public record TransferReport(Status status, SprintRef source, SprintRef destination, String estimateName,
                             List<IssueResult> issues, long hiddenIssues, List<String> warnings) {

    /** PREVIEW for a preview; the others describe a run, judged by the selected issues if there was a selection. */
    public enum Status { PREVIEW, NOTHING_TO_MOVE, COMPLETED, PARTIALLY_COMPLETED, FAILED }
}
