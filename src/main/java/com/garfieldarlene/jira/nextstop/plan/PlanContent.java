package com.garfieldarlene.jira.nextstop.plan;

import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Move;

import java.util.List;

/**
 * What a user saves.
 *
 * @param revision the saved plan this replaces; null if there was none
 * @param runAt    when to run it, in ISO 8601 with a time zone; null to only keep it
 */
public record PlanContent(Long revision, String runAt, List<Move> moves, Destination rest) {
}
