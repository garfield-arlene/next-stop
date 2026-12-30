package com.garfieldarlene.jira.nextstop.run;

import com.garfieldarlene.jira.nextstop.plan.StoredPlan;
import com.garfieldarlene.jira.nextstop.software.SprintRef;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** The history of runs. Checks no permissions. */
public interface RunStore {

    /** Records that a user starts a run. Returns its id. */
    long start(long boardId, SprintRef sprint, String userKey);

    /**
     * Turns a due plan into a run, in one step, so that it can never run twice.
     *
     * @return the run's id, or empty if the plan has been changed, deleted or run in the meantime
     */
    Optional<Long> start(StoredPlan plan);

    /** Records how a run went. The report is null if nothing was attempted. */
    void finish(long id, RunStatus status, String message, TransferReport report);

    /** Forgets a run that was refused. */
    void discard(long id);

    Optional<StoredRun> find(long id);

    /** The board's runs, the latest first. */
    List<StoredRun> latest(long boardId, int limit);

    void deleteStartedBefore(Instant time);
}
