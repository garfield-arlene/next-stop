package com.garfieldarlene.jira.nextstop.transfer;

import java.util.List;

/**
 * What to move where. Boxed so that a missing value can be reported instead of read as zero.
 *
 * @param issueKeys the issues to move, or null for every eligible issue. A preview ignores it.
 */
public record TransferRequest(Long sourceBoardId, Long sourceSprintId,
                              Long destinationBoardId, Long destinationSprintId,
                              List<String> issueKeys) {
}
