package com.garfieldarlene.jira.nextstop.plan;

import com.atlassian.activeobjects.external.ActiveObjects;
import com.atlassian.jira.component.ComponentAccessor;
import com.atlassian.jira.user.ApplicationUser;
import net.java.ao.DBParam;
import net.java.ao.Query;

import java.util.Arrays;
import java.util.Date;
import java.util.Optional;

/** {@link PlanStore} in Jira's database, shared by all nodes of a cluster. */
public class DatabasePlanStore implements PlanStore {

    private final ActiveObjects database;

    public DatabasePlanStore(ActiveObjects database) {
        this.database = database;
    }

    @Override
    public Optional<SavedPlan> find(long sprintId) {
        return Arrays.stream(rows(sprintId)).findFirst().map(row -> new SavedPlan(row.getID(), name(row.getSavedBy()),
            row.getSavedAt().toInstant().toString(), PlanJson.moves(row.getContent()), PlanJson.rest(row.getContent())));
    }

    @Override
    public boolean save(long sprintId, PlanContent content, String userKey) {
        try {
            return database.executeInTransaction(() -> {
                // Deleting decides who wins when two users replace the same revision: only one finds the row.
                if (content.revision() == null ? rows(sprintId).length > 0 : !delete(sprintId, content.revision())) {
                    return false;
                }
                database.create(PlanRow.class,
                    new DBParam("SPRINT_ID", sprintId),
                    new DBParam("SAVED_BY", userKey),
                    new DBParam("SAVED_AT", new Date()),
                    new DBParam("CONTENT", PlanJson.write(content.moves(), content.rest())));
                return true;
            });
        } catch (RuntimeException e) {
            // Two users may create the first plan at once. The database then refuses the second one.
            if (content.revision() == null && rows(sprintId).length > 0) {
                return false;
            }
            throw e;
        }
    }

    @Override
    public boolean delete(long sprintId, long revision) {
        return database.deleteWithSQL(PlanRow.class, "ID = ? AND SPRINT_ID = ?", Math.toIntExact(revision), sprintId) > 0;
    }

    private PlanRow[] rows(long sprintId) {
        return database.find(PlanRow.class, Query.select().where("SPRINT_ID = ?", sprintId));
    }

    private static String name(String userKey) {
        ApplicationUser user = ComponentAccessor.getUserManager().getUserByKey(userKey);
        return user == null ? userKey : user.getDisplayName();
    }
}
