package com.garfieldarlene.jira.nextstop.run;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.garfieldarlene.jira.nextstop.plan.PlanStore;
import com.garfieldarlene.jira.nextstop.plan.StoredPlan;
import com.garfieldarlene.jira.nextstop.software.SprintRef;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport;
import net.java.ao.DBParam;
import net.java.ao.Query;

import java.time.Instant;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Optional;

/** {@link RunStore} in Jira's database. */
public class DatabaseRunStore implements RunStore {

    private final ActiveObjects database;
    private final PlanStore plans;

    public DatabaseRunStore(ActiveObjects database, PlanStore plans) {
        this.database = database;
        this.plans = plans;
    }

    @Override
    public long start(long boardId, SprintRef sprint, String userKey) {
        return create(boardId, sprint.id(), sprint.name(), userKey, null);
    }

    @Override
    public Optional<Long> start(StoredPlan plan) {
        return database.executeInTransaction(() -> plans.delete(plan.sprintId(), plan.revision())
            ? Optional.of(create(plan.boardId(), plan.sprintId(), plan.sprintName(), plan.userKey(), Date.from(plan.runAt())))
            : Optional.empty());
    }

    private long create(long boardId, long sprintId, String sprintName, String userKey, Date scheduledFor) {
        return database.create(RunRow.class,
            new DBParam("BOARD_ID", boardId),
            new DBParam("SPRINT_ID", sprintId),
            new DBParam("SPRINT_NAME", sprintName),
            new DBParam("USER_KEY", userKey),
            new DBParam("SCHEDULED_FOR", scheduledFor),
            new DBParam("STARTED_AT", new Date()),
            new DBParam("STATUS", RunStatus.RUNNING.name())).getID();
    }

    @Override
    public void finish(long id, RunStatus status, String message, TransferReport report) {
        RunRow row = database.get(RunRow.class, Math.toIntExact(id));
        row.setStatus(status.name());
        row.setMessage(message);
        row.setReport(report == null ? null : RunJson.write(report));
        row.setFinishedAt(status == RunStatus.INTERRUPTED ? null : new Date());
        row.save();
    }

    @Override
    public void discard(long id) {
        database.deleteWithSQL(RunRow.class, "ID = ?", Math.toIntExact(id));
    }

    @Override
    public Optional<StoredRun> find(long id) {
        // Ids come from the browser, and row ids are ints: a larger number cannot be a row.
        return id == (int) id ? read(Query.select().where("ID = ?", (int) id)).stream().findFirst() : Optional.empty();
    }

    @Override
    public List<StoredRun> latest(long boardId, int limit) {
        return read(Query.select().where("BOARD_ID = ?", boardId).order("ID DESC").limit(limit));
    }

    @Override
    public void deleteStartedBefore(Instant time) {
        database.deleteWithSQL(RunRow.class, "STARTED_AT < ?", Date.from(time));
    }

    private List<StoredRun> read(Query query) {
        return Arrays.stream(database.find(RunRow.class, query)).map(row -> {
            RunJson report = RunJson.read(row.getReport());
            return new StoredRun(row.getID(), row.getBoardId(), row.getSprintId(), row.getSprintName(), row.getUserKey(),
                instant(row.getScheduledFor()), instant(row.getStartedAt()), instant(row.getFinishedAt()),
                RunStatus.valueOf(row.getStatus()), row.getMessage(), report.targets(), report.issues(), report.hiddenIssues());
        }).toList();
    }

    private static Instant instant(Date date) {
        return date == null ? null : date.toInstant();
    }
}
