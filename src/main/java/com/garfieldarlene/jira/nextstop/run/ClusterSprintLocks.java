package com.garfieldarlene.jira.nextstop.run;

import com.atlassian.beehive.ClusterLockService;

import java.util.concurrent.locks.Lock;

/** {@link SprintLocks} from Jira's cluster locks. */
public class ClusterSprintLocks implements SprintLocks {

    private final ClusterLockService locks;

    public ClusterSprintLocks(ClusterLockService locks) {
        this.locks = locks;
    }

    @Override
    public Lock of(long sprintId) {
        return locks.getLockForName("com.garfieldarlene.jira.next-stop.sprint." + sprintId);
    }
}
