package com.garfieldarlene.jira.nextstop.plan;

import java.util.Optional;

/** Keeps at most one plan per sprint. Checks revisions, but no permissions. */
public interface PlanStore {

    Optional<SavedPlan> find(long sprintId);

    /** Creates or replaces the sprint's plan. Returns false if its revision is no longer the expected one. */
    boolean save(long sprintId, PlanContent content, String userKey);

    /** Returns false if there is no plan with this revision. */
    boolean delete(long sprintId, long revision);
}
