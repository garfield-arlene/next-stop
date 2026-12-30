package com.garfieldarlene.jira.nextstop.plan;

import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Move;

import java.util.List;

/**
 * The plan that is kept for a sprint, as shown to users. Times are in ISO 8601.
 *
 * @param revision different after every save, so that an outdated page cannot overwrite a newer plan
 * @param savedBy  display name of the user who saved it last, and on whose behalf it runs
 * @param runAt    when it runs by itself; null if it is not scheduled
 */
public record SavedPlan(long revision, long boardId, long sprintId, String sprintName, String savedBy, String savedAt,
                        String runAt, List<Move> moves, Destination rest) {
}
