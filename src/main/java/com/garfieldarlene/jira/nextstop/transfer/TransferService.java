package com.garfieldarlene.jira.nextstop.transfer;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.software.BoardRef;
import com.garfieldarlene.jira.nextstop.software.Estimates;
import com.garfieldarlene.jira.nextstop.software.JiraSoftware;
import com.garfieldarlene.jira.nextstop.software.SprintRef;
import com.garfieldarlene.jira.nextstop.transfer.Destination.Kind;
import com.garfieldarlene.jira.nextstop.transfer.IssueResult.Outcome;
import com.garfieldarlene.jira.nextstop.transfer.TransferException.Reason;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport.Status;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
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
    static final String NOT_CONFIRMED = "Jira accepted the move, but the issue did not arrive.";

    private static final int MAX_KEY_LENGTH = 255;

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

    /** The active sprint, if the user may move issues out of it. */
    public SprintRef requireSource(ApplicationUser user, long boardId, long sprintId) {
        requireBoardAdmin(user, boardId);
        SprintRef source = requireSprint(user, boardId, sprintId);
        if (source.state() != SprintRef.State.ACTIVE) {
            throw new TransferException(Reason.INVALID, "\"" + source.name() + "\" is not an active sprint.");
        }
        return source;
    }

    /** The active sprint of a request, if the user may move issues out of it. */
    public SprintRef requireSource(ApplicationUser user, TransferRequest request) {
        requireSourceNamed(request);
        return requireSource(user, request.sourceBoardId(), request.sourceSprintId());
    }

    private static void requireSourceNamed(TransferRequest request) {
        if (request == null || request.sourceBoardId() == null || request.sourceSprintId() == null) {
            throw new TransferException(Reason.INVALID, "Choose a source board and sprint.");
        }
    }

    /** Shows what {@link #run} would do, without changing anything. */
    public TransferReport preview(ApplicationUser user, TransferRequest request) {
        Plan plan = plan(user, request);
        return plan.report(Status.PREVIEW, plan.candidates.stream().map(Candidate::result).toList());
    }

    /** Carries out the plan. Moves one issue at a time, so that one failure does not affect the others. */
    public TransferReport run(ApplicationUser user, TransferRequest request) {
        Plan plan = plan(user, request);
        if (plan.targets.isEmpty()) {
            throw new TransferException(Reason.INVALID, "Choose where to send at least one issue.");
        }
        List<IssueResult> results = plan.candidates.stream()
            .map(c -> c.result.outcome() == Outcome.READY ? move(user, c, plan) : c.result).toList();
        List<IssueResult> meantToMove = results.stream().filter(r -> r.outcome() != Outcome.STAYS).toList();
        TransferReport report = plan.report(status(meantToMove, plan.movesRest ? plan.hiddenIssues : 0), results);
        long moved = count(results, Outcome.MOVED);
        LOG.info("Transfer from sprint {} by {}: {}, {} moved, {} not moved, {} left as planned, {} hidden",
            plan.source.id(), user.getKey(), report.status(), moved, meantToMove.size() - moved,
            results.size() - meantToMove.size(), plan.hiddenIssues);
        return report;
    }

    private IssueResult move(ApplicationUser user, Candidate candidate, Plan plan) {
        long issueId = candidate.issueId;
        Target target = plan.targets.get(candidate.result.target());
        boolean toBacklog = target.kind() == Kind.BACKLOG;
        try {
            if (!jiraSoftware.isInSprint(user, issueId, plan.source.id())) {
                return candidate.result.with(Outcome.SKIPPED, LEFT_SPRINT);
            }
            Optional<String> error = toBacklog ? jiraSoftware.moveIssueToBacklog(user, issueId)
                : jiraSoftware.moveIssue(user, issueId, target.sprintId());
            if (error.isPresent()) {
                return candidate.result.with(Outcome.FAILED, error.get());
            }
            boolean arrived = toBacklog ? !jiraSoftware.isInSprint(user, issueId, plan.source.id())
                : jiraSoftware.isInSprint(user, issueId, target.sprintId());
            return arrived ? candidate.result.with(Outcome.MOVED, null)
                : candidate.result.with(Outcome.FAILED, NOT_CONFIRMED);
        } catch (RuntimeException e) {
            // Keep going: the user needs to know what happened to the remaining issues too.
            LOG.error("Could not move issue {} from sprint {}", candidate.result.key(), plan.source.id(), e);
            return candidate.result.with(Outcome.FAILED, "Unexpected error. See the Jira log for details.");
        }
    }

    private Plan plan(ApplicationUser user, TransferRequest request) {
        requireSourceNamed(request);
        Destination rest = request.rest() == null ? Destination.STAY : valid(request.rest(), request);
        Map<String, Destination> chosen = chosen(request);

        SprintRef source = requireSource(user, request.sourceBoardId(), request.sourceSprintId());

        // The same destination may be named more than once; it is checked and reported once.
        Set<Destination> wanted = new LinkedHashSet<>(chosen.values());
        wanted.add(rest);
        wanted.removeIf(d -> d.kind() == Kind.STAY);
        List<Destination> destinations = List.copyOf(wanted);
        List<Target> targets = destinations.stream().map(d -> target(user, d)).toList();

        List<Issue> issues = jiraSoftware.incompleteIssues(user, source.id(), request.sourceBoardId());
        long total = jiraSoftware.countAllIncompleteIssues(user, source.id(), request.sourceBoardId());
        Estimates estimates = jiraSoftware.estimates(user, request.sourceBoardId(), issues);
        Map<Long, Set<Long>> onBoard = onBoards(user, issues, targets);

        List<Candidate> candidates = new ArrayList<>();
        for (Issue issue : issues) {
            Destination own = chosen.remove(issue.getKey());
            int index = destinations.indexOf(own == null ? rest : own);
            String problem = index < 0 ? null : problem(user, issue, targets.get(index), onBoard);
            Outcome outcome = index < 0 ? Outcome.STAYS : problem == null ? Outcome.READY : Outcome.SKIPPED;
            candidates.add(new Candidate(issue.getId(), new IssueResult(issue.getKey(), issue.getSummary(),
                issue.getStatus().getName(),
                issue.getPriority() == null ? null : issue.getPriority().getName(),
                issue.getPriority() == null ? null : issue.getPriority().getSequence(),
                estimates.values().get(issue.getId()), index < 0 ? null : index, outcome, problem)));
        }
        // Finished, moved elsewhere, hidden or never existed: say the same for all, to disclose nothing.
        chosen.forEach((key, destination) -> {
            if (destination.kind() != Kind.STAY) {
                candidates.add(new Candidate(0, new IssueResult(key, null, null, null, null, null,
                    destinations.indexOf(destination), Outcome.SKIPPED, NOT_FOUND)));
            }
        });
        return new Plan(source, estimates.name(), targets, candidates, Math.max(0, total - issues.size()),
            rest.kind() != Kind.STAY);
    }

    /** The destination of every issue that has its own. An issue can only go to one place. */
    private static Map<String, Destination> chosen(TransferRequest request) {
        Map<String, Destination> chosen = new LinkedHashMap<>();
        for (Move move : request.moves() == null ? List.<Move>of() : request.moves()) {
            if (move == null || move.issueKeys() == null || move.issueKeys().isEmpty()
                || move.issueKeys().stream().anyMatch(Objects::isNull)) {
                throw new TransferException(Reason.INVALID, "Select at least one issue for every move.");
            }
            Destination destination = valid(move.destination(), request);
            for (String key : move.issueKeys()) {
                if (key.length() > MAX_KEY_LENGTH) {
                    throw new TransferException(Reason.INVALID, "This is not an issue key: " + key.substring(0, 20) + "...");
                }
                Destination previous = chosen.put(key, destination);
                if (previous != null && !previous.equals(destination)) {
                    throw new TransferException(Reason.INVALID, key + " has more than one destination.");
                }
            }
        }
        return chosen;
    }

    /** Refuses what can never work. Whether the user may use the destination is checked by {@link #target}. */
    private static Destination valid(Destination destination, TransferRequest request) {
        if (destination == null || destination.kind() == null
            || destination.kind() == Kind.SPRINT && (destination.boardId() == null || destination.sprintId() == null)) {
            throw new TransferException(Reason.INVALID, "Choose a destination for every move.");
        }
        if (destination.kind() != Kind.SPRINT) {
            return new Destination(destination.kind(), null, null);
        }
        if (destination.sprintId().equals(request.sourceSprintId())) {
            throw new TransferException(Reason.INVALID, "The source and destination sprint must be different.");
        }
        return destination;
    }

    /** Checks a destination. A problem only affects the issues that were to go there, not the other moves. */
    private Target target(ApplicationUser user, Destination destination) {
        if (destination.kind() == Kind.BACKLOG) {
            return new Target(Kind.BACKLOG, null, null, null, null);
        }
        long board = destination.boardId();
        long sprint = destination.sprintId();
        try {
            requireBoardAdmin(user, board);
            return new Target(Kind.SPRINT, board, sprint, requireSprint(user, board, sprint).name(), null);
        } catch (TransferException e) {
            return new Target(Kind.SPRINT, board, sprint, null, e.getMessage());
        }
    }

    /** For each board that issues go to: which of them its filter includes. */
    private Map<Long, Set<Long>> onBoards(ApplicationUser user, List<Issue> issues, List<Target> targets) {
        List<Long> ids = issues.stream().map(Issue::getId).toList();
        Map<Long, Set<Long>> result = new HashMap<>();
        for (Target target : targets) {
            if (target.kind() == Kind.SPRINT && target.problem() == null) {
                result.computeIfAbsent(target.boardId(), board -> jiraSoftware.issuesOnBoard(user, board, ids));
            }
        }
        return result;
    }

    private String problem(ApplicationUser user, Issue issue, Target target, Map<Long, Set<Long>> onBoard) {
        if (target.problem() != null) {
            return target.problem();
        }
        if (!jiraSoftware.canMoveIssue(user, issue)) {
            return NOT_EDITABLE;
        }
        return target.kind() == Kind.BACKLOG || onBoard.get(target.boardId()).contains(issue.getId()) ? null : NOT_ON_BOARD;
    }

    /** Refuses users who may not configure the board. */
    public void requireBoardAdmin(ApplicationUser user, long boardId) {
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
                "The sprint is closed, deleted or no longer on this board (sprint " + sprintId + ", board " + boardId + ")."));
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
    }

    private record Plan(SprintRef source, String estimateName, List<Target> targets, List<Candidate> candidates,
                        long hiddenIssues, boolean movesRest) {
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
            return new TransferReport(status, source, estimateName, targets, results, hiddenIssues, warnings);
        }
    }
}
