package com.garfieldarlene.jira.nextstop.run;

import com.atlassian.sal.api.lifecycle.LifecycleAware;
import com.atlassian.scheduler.JobRunner;
import com.atlassian.scheduler.JobRunnerRequest;
import com.atlassian.scheduler.JobRunnerResponse;
import com.atlassian.scheduler.SchedulerService;
import com.atlassian.scheduler.SchedulerServiceException;
import com.atlassian.scheduler.config.JobConfig;
import com.atlassian.scheduler.config.JobId;
import com.atlassian.scheduler.config.JobRunnerKey;
import com.atlassian.scheduler.config.RunMode;
import com.atlassian.scheduler.config.Schedule;

import java.time.Duration;
import java.time.Instant;
import java.util.Date;

/**
 * Looks for due plans every minute, on one node of the cluster. The database alone says what is due, so
 * nothing is lost when Jira was not running at the time.
 */
public class RunScheduler implements LifecycleAware, JobRunner {

    private static final JobRunnerKey RUNNER = JobRunnerKey.of("com.garfieldarlene.jira.next-stop.due-plans");
    private static final JobId JOB = JobId.of("com.garfieldarlene.jira.next-stop.due-plans");
    private static final Duration INTERVAL = Duration.ofMinutes(1);

    private final SchedulerService scheduler;
    private final RunService runs;

    public RunScheduler(SchedulerService scheduler, RunService runs) {
        this.scheduler = scheduler;
        this.runs = runs;
    }

    @Override
    public void onStart() {
        scheduler.registerJobRunner(RUNNER, this);
        try {
            scheduler.scheduleJob(JOB, JobConfig.forJobRunnerKey(RUNNER).withRunMode(RunMode.RUN_ONCE_PER_CLUSTER)
                .withSchedule(Schedule.forInterval(INTERVAL.toMillis(), Date.from(Instant.now().plus(INTERVAL)))));
        } catch (SchedulerServiceException e) {
            throw new IllegalStateException("Next Stop cannot run scheduled transfers", e);
        }
    }

    @Override
    public void onStop() {
        scheduler.unregisterJobRunner(RUNNER);
    }

    @Override
    public JobRunnerResponse runJob(JobRunnerRequest request) {
        runs.runDue(Instant.now());
        return JobRunnerResponse.success();
    }
}
