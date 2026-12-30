package com.garfieldarlene.jira.nextstop.transfer;

import com.garfieldarlene.jira.nextstop.software.SprintRef;

import java.util.List;

/**
 * The result of a preview or a run.
 *
 * @param estimateName what the source board estimates in; null if it does not estimate
 * @param targets      the plan's destinations, without STAY. Issues refer to them by position
 * @param hiddenIssues incomplete issues the user cannot see; only their number is ever disclosed
 */
public record TransferReport(Status status, SprintRef source, String estimateName, List<Target> targets,
                             List<IssueResult> issues, long hiddenIssues, List<String> warnings) {

    /** PREVIEW for a preview; the others describe a run, judged by the issues that were meant to move. */
    public enum Status { PREVIEW, NOTHING_TO_MOVE, COMPLETED, PARTIALLY_COMPLETED, FAILED }
}
