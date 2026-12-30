package com.garfieldarlene.jira.nextstop.transfer;

import java.util.List;

/**
 * The plan for a sprint. Boxed so that a missing value can be reported instead of read as zero.
 *
 * @param moves issues with a destination of their own; null for none
 * @param rest  where every other incomplete issue goes; null to leave them in the sprint
 */
public record TransferRequest(Long sourceBoardId, Long sourceSprintId, List<Move> moves, Destination rest) {
}
