package com.garfieldarlene.jira.nextstop.transfer;

import java.util.List;

/** One part of a transfer: these issues go there. */
public record Move(Destination destination, List<String> issueKeys) {
}
