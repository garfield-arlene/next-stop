package com.garfieldarlene.jira.nextstop.plan;

import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Move;

import java.util.List;

/**
 * The plan that is kept for a sprint.
 *
 * @param revision different after every save, so that an outdated page cannot overwrite a newer plan
 * @param savedBy  display name of the user who saved it last
 * @param savedAt  in ISO 8601
 */
public record SavedPlan(long revision, String savedBy, String savedAt, List<Move> moves, Destination rest) {
}
