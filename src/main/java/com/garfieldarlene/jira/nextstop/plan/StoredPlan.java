package com.garfieldarlene.jira.nextstop.plan;

import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Move;
import com.garfieldarlene.jira.nextstop.transfer.TransferRequest;

import java.time.Instant;
import java.util.List;

/**
 * A plan as it is stored.
 *
 * @param userKey who saved it last, and on whose behalf it runs
 * @param runAt   when to run it; null if it is not scheduled
 */
public record StoredPlan(long revision, long boardId, long sprintId, String sprintName, String userKey, Instant savedAt,
                         Instant runAt, List<Move> moves, Destination rest) {

    public TransferRequest request() {
        return new TransferRequest(boardId, sprintId, moves, rest);
    }
}
