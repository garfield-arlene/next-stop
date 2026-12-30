package com.garfieldarlene.jira.nextstop.plan;

import net.java.ao.Entity;
import net.java.ao.schema.Indexed;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;
import net.java.ao.schema.Unique;

import java.util.Date;

/** A saved plan in the database. Rows are never updated but replaced, so the id serves as the revision. */
@Table("PLAN")
public interface PlanRow extends Entity {

    /** Unique, so that two nodes cannot both create a plan for a sprint. */
    @NotNull
    @Unique
    long getSprintId();

    void setSprintId(long sprintId);

    /** Null, like the name, only for plans that were saved by an early build of 2.0. */
    Long getBoardId();

    void setBoardId(Long boardId);

    String getSprintName();

    void setSprintName(String name);

    /** Null if the plan is not scheduled. */
    @Indexed
    Date getRunAt();

    void setRunAt(Date date);

    @NotNull
    String getSavedBy();

    void setSavedBy(String userKey);

    @NotNull
    Date getSavedAt();

    void setSavedAt(Date date);

    /** See {@link PlanJson}. */
    @NotNull
    @StringLength(StringLength.UNLIMITED)
    String getContent();

    void setContent(String json);
}
