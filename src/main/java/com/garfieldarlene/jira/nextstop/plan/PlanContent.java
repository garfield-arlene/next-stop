package com.garfieldarlene.jira.nextstop.plan;

import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Move;

import java.util.List;

/**
 * What a user saves.
 *
 * @param revision the saved plan this replaces; null if there was none
 */
public record PlanContent(Long revision, List<Move> moves, Destination rest) {
}
