package com.garfieldarlene.jira.nextstop.transfer;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.software.BoardRef;
import com.garfieldarlene.jira.nextstop.software.Estimates;
import com.garfieldarlene.jira.nextstop.software.JiraSoftware;
import com.garfieldarlene.jira.nextstop.software.SprintRef;
import com.garfieldarlene.jira.nextstop.transfer.IssueResult.Outcome;
import com.garfieldarlene.jira.nextstop.transfer.TransferException.Reason;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Previews and runs transfers. A run repeats every check of the preview, so nothing depends on how
 * old the preview is or on what the browser sent.
 */
public class TransferService {

    static final String NOT_EDITABLE = "You do not have permission to edit this issue or change its sprint.";
    static final String NOT_ON_BOARD = "The destination board's filter does not include this issue.";
    static final String LEFT_SPRINT = "The issue left the source sprint before it could be moved.";
    static final String NOT_FOUND = "This is not an incomplete issue of the source sprint, or you cannot see it.";
    static final String NOT_CONFIRMED = "Jira accepted the move, but the issue is not in the destination sprint.";

    private static final Logger LOG = LoggerFactory.getLogger(TransferService.class);

    private final JiraSoftware jiraSoftware;

    public TransferService(JiraSoftware jiraSoftware) {
        this.jiraSoftware = jiraSoftware;
    }

    /** Sprint boards the user can use as a source or destination. */
    public List<BoardRef> boards(ApplicationUser user) {
        return jiraSoftware.administeredBoards(user);
    }

    /** Active and future sprints on a board the user administers. */
    public List<SprintRef> sprints(ApplicationUser user, long boardId) {
        requireBoardAdmin(user, boardId);
        return jiraSoftware.openSprints(user, boardId);
    }

    /** Shows what {@link #run} would do, without changing anything. */
    public TransferReport preview(ApplicationUser user, TransferRequest request) {
        Plan plan = plan(user, request);
        return plan.report(Status.PREVIEW, plan.candidates.stream().map(c -> c.result).toList());
    }

    /**
     * Moves the selected issues, or every eligible one if the request selects none in particular.
     * Moves one at a time, so that one failure does not affect the others.
     */
    public TransferReport run(ApplicationUser user, TransferRequest request) {
        boolean everything = request == null || request.issueKeys() == null;
        Set<String> selected = everything ? new LinkedHashSet<>() : new LinkedHashSet<>(request.issueKeys());
        if (!everything && (selected.isEmpty() || selected.contains(null))) {
            throw new TransferException(Reason.INVALID, "Select at least one issue to move.");
        }
        Plan plan = plan(user, request);
        List<IssueResult> results = new ArrayList<>();
        for (Candidate candidate : plan.candidates) {
            boolean wanted = selected.remove(candidate.result.key()) || everything;
            results.add(candidate.result.outcome() != Outcome.READY ? candidate.result
                : wanted ? move(user, candidate, plan)
                : candidate.with(Outcome.NOT_SELECTED, null));
        }
        // Finished, moved elsewhere, hidden or never existed: say the same for all, to disclose nothing.
        selected.forEach(key -> results.add(new IssueResult(key, null, null, null, null, null, Outcome.SKIPPED, NOT_FOUND)));

        List<IssueResult> judged = everything ? results
            : results.stream().filter(r -> request.issueKeys().contains(r.key())).toList();
        TransferReport report = plan.report(status(judged, everything ? plan.hiddenIssues : 0), results);
        LOG.info("Transfer from sprint {} to sprint {} by {}: {}, {} moved, {} not moved, {} hidden",
            plan.source.id(), plan.destination.id(), user.getKey(), report.status(),
            count(results, Outcome.MOVED), results.size() - count(results, Outcome.MOVED), plan.hiddenIssues);
        return report;
    }

    private IssueResult move(ApplicationUser user, Candidate candidate, Plan plan) {
        long issueId = candidate.issueId;
        try {
            if (!jiraSoftware.isInSprint(user, issueId, plan.source.id())) {
                return candidate.with(Outcome.SKIPPED, LEFT_SPRINT);
            }
            Optional<String> error = jiraSoftware.moveIssue(user, issueId, plan.destination.id());
            if (error.isPresent()) {
                return candidate.with(Outcome.FAILED, error.get());
            }
            return jiraSoftware.isInSprint(user, issueId, plan.destination.id())
                ? candidate.with(Outcome.MOVED, null)
                : candidate.with(Outcome.FAILED, NOT_CONFIRMED);
        } catch (RuntimeException e) {
            // Keep going: the user needs to know what happened to the remaining issues too.
            LOG.error("Could not move issue {} to sprint {}", candidate.result.key(), plan.destination.id(), e);
            return candidate.with(Outcome.FAILED, "Unexpected error. See the Jira log for details.");
        }
    }

    private Plan plan(ApplicationUser user, TransferRequest request) {
        if (request == null || request.sourceBoardId() == null || request.sourceSprintId() == null
            || request.destinationBoardId() == null || request.destinationSprintId() == null) {
            throw new TransferException(Reason.INVALID, "Choose a source and a destination board and sprint.");
        }
        if (request.sourceSprintId().equals(request.destinationSprintId())) {
            throw new TransferException(Reason.INVALID, "The source and destination sprint must be different.");
        }
        requireBoardAdmin(user, request.sourceBoardId());
        requireBoardAdmin(user, request.destinationBoardId());

        SprintRef source = requireSprint(user, request.sourceBoardId(), request.sourceSprintId());
        if (source.state() != SprintRef.State.ACTIVE) {
            throw new TransferException(Reason.INVALID, "\"" + source.name() + "\" is not an active sprint.");
        }
        SprintRef destination = requireSprint(user, request.destinationBoardId(), request.destinationSprintId());

        List<Issue> issues = jiraSoftware.incompleteIssues(user, source.id(), request.sourceBoardId());
        long total = jiraSoftware.countAllIncompleteIssues(user, source.id(), request.sourceBoardId());
        Set<Long> onBoard = jiraSoftware.issuesOnBoard(user, request.destinationBoardId(),
            issues.stream().map(Issue::getId).toList());

        Estimates estimates = jiraSoftware.estimates(user, request.sourceBoardId(), issues);
        List<Candidate> candidates = issues.stream().map(issue -> {
            String problem = !jiraSoftware.canMoveIssue(user, issue) ? NOT_EDITABLE
                : !onBoard.contains(issue.getId()) ? NOT_ON_BOARD
                : null;
            return new Candidate(issue.getId(), new IssueResult(issue.getKey(), issue.getSummary(),
                issue.getStatus().getName(),
                issue.getPriority() == null ? null : issue.getPriority().getName(),
                issue.getPriority() == null ? null : issue.getPriority().getSequence(),
                estimates.values().get(issue.getId()), problem == null ? Outcome.READY : Outcome.SKIPPED, problem));
        }).toList();
        return new Plan(source, destination, estimates.name(), candidates, Math.max(0, total - issues.size()));
    }

    private void requireBoardAdmin(ApplicationUser user, long boardId) {
        BoardRef board = jiraSoftware.board(user, boardId).orElseThrow(() -> new TransferException(
            Reason.NOT_FOUND, "Board " + boardId + " does not exist, does not use sprints, or is not visible to you."));
        if (!jiraSoftware.canAdministerBoard(user, boardId)) {
            throw new TransferException(Reason.FORBIDDEN,
                "You are not an administrator of the board \"" + board.name() + "\".");
        }
    }

    private SprintRef requireSprint(ApplicationUser user, long boardId, long sprintId) {
        SprintRef sprint = jiraSoftware.openSprints(user, boardId).stream()
            .filter(s -> s.id() == sprintId).findFirst()
            .orElseThrow(() -> new TransferException(Reason.INVALID,
                "Sprint " + sprintId + " is not an active or future sprint on board " + boardId + "."));
        if (!jiraSoftware.canManageSprint(user, sprintId)) {
            throw new TransferException(Reason.FORBIDDEN,
                "You do not have permission to manage the sprint \"" + sprint.name() + "\".");
        }
        return sprint;
    }

    private static Status status(List<IssueResult> results, long hiddenIssues) {
        if (results.isEmpty() && hiddenIssues == 0) {
            return Status.NOTHING_TO_MOVE;
        }
        long moved = count(results, Outcome.MOVED);
        if (moved == 0) {
            return Status.FAILED;
        }
        return moved == results.size() && hiddenIssues == 0 ? Status.COMPLETED : Status.PARTIALLY_COMPLETED;
    }

    private static long count(List<IssueResult> results, Outcome outcome) {
        return results.stream().filter(r -> r.outcome() == outcome).count();
    }

    private record Candidate(long issueId, IssueResult result) {
        IssueResult with(Outcome outcome, String message) {
            return result.with(outcome, message);
        }
    }

    private record Plan(SprintRef source, SprintRef destination, String estimateName, List<Candidate> candidates,
                        long hiddenIssues) {
        TransferReport report(Status status, List<IssueResult> results) {
            List<String> warnings = new ArrayList<>();
            if (hiddenIssues > 0) {
                warnings.add(hiddenIssues + (hiddenIssues == 1 ? " incomplete issue is" : " incomplete issues are")
                    + " hidden from you and will stay in \"" + source.name() + "\".");
            }
            if (source.autoManaged()) {
                warnings.add("Jira closes \"" + source.name() + "\" automatically soon after its end date"
                    + (source.endDate() == null ? "." : " (" + source.endDate() + ").")
                    + " Move the issues before then.");
            }
            return new TransferReport(status, source, destination, estimateName, results, hiddenIssues, warnings);
        }
    }
}
