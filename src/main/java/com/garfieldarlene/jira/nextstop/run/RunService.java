package com.garfieldarlene.jira.nextstop.run;

import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.plan.PlanStore;
import com.garfieldarlene.jira.nextstop.plan.StoredPlan;
import com.garfieldarlene.jira.nextstop.software.JiraSoftware;
import com.garfieldarlene.jira.nextstop.software.JiraUsers;
import com.garfieldarlene.jira.nextstop.software.SprintRef;
import com.garfieldarlene.jira.nextstop.transfer.IssueResult.Outcome;
import com.garfieldarlene.jira.nextstop.transfer.TransferException;
import com.garfieldarlene.jira.nextstop.transfer.TransferException.Reason;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport;
import com.garfieldarlene.jira.nextstop.transfer.TransferRequest;
import com.garfieldarlene.jira.nextstop.transfer.TransferService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.Lock;

/** Runs transfers, directly or when they are due, and keeps their history. */
public class RunService {

    static final String BUSY = "Issues are already being moved out of this sprint. Try again in a moment.";
    static final String UNEXPECTED = "Unexpected error. See the Jira log for details.";
    static final Duration HISTORY = Duration.ofDays(365);
    private static final int LISTED = 20;

    private static final Logger LOG = LoggerFactory.getLogger(RunService.class);

    private final TransferService transfers;
    private final PlanStore plans;
    private final RunStore runs;
    private final JiraSoftware jiraSoftware;
    private final JiraUsers users;
    private final SprintLocks locks;

    public RunService(TransferService transfers, PlanStore plans, RunStore runs, JiraSoftware jiraSoftware,
                      JiraUsers users, SprintLocks locks) {
        this.transfers = transfers;
        this.plans = plans;
        this.runs = runs;
        this.jiraSoftware = jiraSoftware;
        this.users = users;
        this.locks = locks;
    }

    /**
     * Runs a transfer now. This uses up the saved plan it came from, unless nothing could be moved.
     *
     * @param revision the saved plan the user started from, or null
     */
    public TransferReport runNow(ApplicationUser user, TransferRequest request, Long revision) {
        SprintRef source = transfers.requireSource(user, request);
        Lock lock = locks.of(source.id());
        if (!lock.tryLock()) {
            throw new TransferException(Reason.CONFLICT, BUSY);
        }
        try {
            long run = runs.start(request.sourceBoardId(), source, user.getKey());
            TransferReport report;
            try {
                report = transfers.run(user, request);
            } catch (TransferException e) {
                runs.discard(run);
                throw e;
            } catch (RuntimeException e) {
                runs.finish(run, RunStatus.FAILED, UNEXPECTED, null);
                throw e;
            }
            runs.finish(run, RunStatus.valueOf(report.status().name()), null, report);
            if (revision != null && report.status() != TransferReport.Status.FAILED) {
                plans.delete(source.id(), revision);
            }
            return report;
        } finally {
            lock.unlock();
        }
    }

    /** Runs every plan whose time has come. A problem with one does not affect the others. */
    public void runDue(Instant now) {
        for (StoredPlan plan : plans.due(now)) {
            try {
                runScheduled(plan);
            } catch (RuntimeException e) {
                LOG.warn("The scheduled transfer from sprint {} could not start. Next Stop will try again.", plan.sprintId(), e);
            }
        }
        runs.deleteStartedBefore(now.minus(HISTORY));
    }

    private void runScheduled(StoredPlan plan) {
        Lock lock = locks.of(plan.sprintId());
        if (!lock.tryLock()) {
            return;
        }
        try {
            Optional<ApplicationUser> user = users.active(plan.userKey());
            String refusal = user.isEmpty()
                ? "The plan runs on behalf of " + users.name(plan.userKey()) + ", whose account is disabled or deleted."
                : refusal(user.get(), plan);
            // From here on the plan is used up. An error before this point leaves it for the next attempt,
            // for example while Jira Software is still starting.
            Optional<Long> run = runs.start(plan);
            if (run.isEmpty()) {
                return;
            }
            if (refusal != null) {
                LOG.warn("The scheduled transfer from sprint {} did not run: {}", plan.sprintId(), refusal);
                runs.finish(run.get(), RunStatus.NOT_RUN, refusal, null);
                return;
            }
            try {
                TransferReport report = users.as(user.get(), () -> transfers.run(user.get(), plan.request()));
                runs.finish(run.get(), RunStatus.valueOf(report.status().name()), null, report);
            } catch (RuntimeException e) {
                LOG.error("The scheduled transfer from sprint {} failed", plan.sprintId(), e);
                runs.finish(run.get(), RunStatus.FAILED, e instanceof TransferException ? e.getMessage() : UNEXPECTED, null);
            }
        } finally {
            lock.unlock();
        }
    }

    /** Why the user may not run the plan, or null. */
    private String refusal(ApplicationUser user, StoredPlan plan) {
        try {
            users.as(user, () -> transfers.requireSource(user, plan.request()));
            return null;
        } catch (TransferException e) {
            return "Refused for " + user.getDisplayName() + ": " + e.getMessage();
        }
    }

    /** The latest runs of a board, without their issues. */
    public List<Run> latest(ApplicationUser user, long boardId) {
        transfers.requireBoardAdmin(user, boardId);
        return runs.latest(boardId, LISTED).stream().map(this::settled).map(run -> view(run, null, 0)).toList();
    }

    /** A run of a board, with the issues that the user can see. */
    public Run find(ApplicationUser user, long boardId, long id) {
        transfers.requireBoardAdmin(user, boardId);
        StoredRun run = runs.find(id).filter(r -> r.boardId() == boardId).map(this::settled)
            .orElseThrow(() -> new TransferException(Reason.NOT_FOUND, "This run does not exist."));
        List<RunIssue> visible = new ArrayList<>();
        for (RunIssue issue : run.issues()) {
            jiraSoftware.summary(user, issue.key()).ifPresent(summary ->
                visible.add(new RunIssue(issue.key(), summary, issue.target(), issue.outcome(), issue.message())));
        }
        return view(run, visible, run.hiddenIssues() + run.issues().size() - visible.size());
    }

    /** Recognises runs that were cut off: they are still marked as running, but nobody holds the lock. */
    private StoredRun settled(StoredRun run) {
        if (run.status() != RunStatus.RUNNING) {
            return run;
        }
        Lock lock = locks.of(run.sprintId());
        if (!lock.tryLock()) {
            return run;
        }
        try {
            // It may have finished between reading it and getting the lock.
            StoredRun current = runs.find(run.id()).orElse(run);
            if (current.status() != RunStatus.RUNNING) {
                return current;
            }
            runs.finish(run.id(), RunStatus.INTERRUPTED, null, null);
            return runs.find(run.id()).orElse(run);
        } finally {
            lock.unlock();
        }
    }

    private Run view(StoredRun run, List<RunIssue> issues, long hidden) {
        long moved = run.issues().stream().filter(i -> i.outcome() == Outcome.MOVED).count();
        long stayed = run.issues().stream().filter(i -> i.outcome() == Outcome.STAYS).count();
        return new Run(run.id(), run.sprintId(), run.sprintName(), users.name(run.userKey()), text(run.scheduledFor()),
            text(run.startedAt()), text(run.finishedAt()), run.status(), run.message(), moved,
            run.issues().size() - moved - stayed, run.targets(), issues, hidden);
    }

    private static String text(Instant time) {
        return time == null ? null : time.toString();
    }
}
