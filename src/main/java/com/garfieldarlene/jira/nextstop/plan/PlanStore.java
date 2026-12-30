package com.garfieldarlene.jira.nextstop.plan;

import java.time.Instant;
import java.util.List;
import java.util.Optional;

/** Keeps at most one plan per sprint. Checks revisions, but no permissions. */
public interface PlanStore {

    Optional<StoredPlan> find(long sprintId);

    /** Every plan with a time to run, the earliest first. */
    List<StoredPlan> scheduled();

    /** The plans whose time has come, the earliest first. */
    List<StoredPlan> due(Instant now);

    /**
     * Creates or replaces the sprint's plan. The new plan gets a revision of its own.
     *
     * @param replaces the revision to replace, or null if there should be no plan yet
     * @return false if that is no longer the current state
     */
    boolean save(StoredPlan plan, Long replaces);

    /** Returns false if there is no plan with this revision. */
    boolean delete(long sprintId, long revision);
}
