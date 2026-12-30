package com.garfieldarlene.jira.nextstop.plan;

import com.atlassian.activeobjects.external.ActiveObjects;
import net.java.ao.DBParam;
import net.java.ao.Query;

import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/** {@link PlanStore} in Jira's database, shared by all nodes of a cluster. */
public class DatabasePlanStore implements PlanStore {

    private final ActiveObjects database;

    public DatabasePlanStore(ActiveObjects database) {
        this.database = database;
    }

    @Override
    public Optional<StoredPlan> find(long sprintId) {
        return read(Query.select().where("SPRINT_ID = ?", sprintId)).stream().findFirst();
    }

    @Override
    public List<StoredPlan> scheduled() {
        return read(Query.select().where("RUN_AT IS NOT NULL").order("RUN_AT ASC"));
    }

    @Override
    public List<StoredPlan> due(Instant now) {
        return read(Query.select().where("RUN_AT <= ?", Date.from(now)).order("RUN_AT ASC"));
    }

    @Override
    public boolean save(StoredPlan plan, Long replaces) {
        long sprintId = plan.sprintId();
        try {
            return database.executeInTransaction(() -> {
                // Deleting decides who wins when two users replace the same revision: only one finds the row.
                if (replaces == null ? exists(sprintId) : !delete(sprintId, replaces)) {
                    return false;
                }
                database.create(PlanRow.class,
                    new DBParam("SPRINT_ID", sprintId),
                    new DBParam("BOARD_ID", plan.boardId()),
                    new DBParam("SPRINT_NAME", plan.sprintName()),
                    new DBParam("RUN_AT", plan.runAt() == null ? null : Date.from(plan.runAt())),
                    new DBParam("SAVED_BY", plan.userKey()),
                    new DBParam("SAVED_AT", Date.from(plan.savedAt())),
                    new DBParam("CONTENT", PlanJson.write(plan.moves(), plan.rest())));
                return true;
            });
        } catch (RuntimeException e) {
            // Two users may create the first plan at once. The database then refuses the second one.
            if (replaces == null && exists(sprintId)) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public boolean delete(long sprintId, long revision) {
        // Revisions come from the browser, and row ids are ints: a larger number cannot be a row.
        return revision == (int) revision
            && database.deleteWithSQL(PlanRow.class, "ID = ? AND SPRINT_ID = ?", (int) revision, sprintId) > 0;
    }

    private boolean exists(long sprintId) {
        return database.count(PlanRow.class, Query.select().where("SPRINT_ID = ?", sprintId)) > 0;
    }

    private List<StoredPlan> read(Query query) {
        return Arrays.stream(database.find(PlanRow.class, query)).map(row -> new StoredPlan(row.getID(),
            row.getBoardId() == null ? 0 : row.getBoardId(), row.getSprintId(), row.getSprintName(), row.getSavedBy(),
            row.getSavedAt().toInstant(), row.getRunAt() == null ? null : row.getRunAt().toInstant(),
            PlanJson.moves(row.getContent()), PlanJson.rest(row.getContent()))).toList();
    }
}
