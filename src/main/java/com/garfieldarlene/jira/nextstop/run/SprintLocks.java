package com.garfieldarlene.jira.nextstop.run;

import java.util.concurrent.locks.Lock;

/** One lock per sprint, valid in the whole cluster. Whoever moves issues out of a sprint holds it. */
@FunctionalInterface
public interface SprintLocks {

    Lock of(long sprintId);
}
