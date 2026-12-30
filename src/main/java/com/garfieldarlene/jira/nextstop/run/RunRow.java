package com.garfieldarlene.jira.nextstop.run;

import net.java.ao.Entity;
import net.java.ao.schema.Indexed;
import net.java.ao.schema.NotNull;
import net.java.ao.schema.StringLength;
import net.java.ao.schema.Table;

import java.util.Date;

/** A run in the database. */
@Table("RUN")
public interface RunRow extends Entity {

    @NotNull
    @Indexed
    long getBoardId();

    void setBoardId(long boardId);

    @NotNull
    long getSprintId();

    void setSprintId(long sprintId);

    String getSprintName();

    void setSprintName(String name);

    @NotNull
    String getUserKey();

    void setUserKey(String userKey);

    Date getScheduledFor();

    void setScheduledFor(Date date);

    @NotNull
    @Indexed
    Date getStartedAt();

    void setStartedAt(Date date);

    Date getFinishedAt();

    void setFinishedAt(Date date);

    @NotNull
    String getStatus();

    void setStatus(String status);

    @StringLength(StringLength.UNLIMITED)
    String getMessage();

    void setMessage(String message);

    /** See {@link RunJson}. Null if nothing was attempted. */
    @StringLength(StringLength.UNLIMITED)
    String getReport();

    void setReport(String json);
}
