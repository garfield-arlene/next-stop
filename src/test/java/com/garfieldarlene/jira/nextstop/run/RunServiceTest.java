package com.garfieldarlene.jira.nextstop.run;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.contains;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.plan.PlanStore;
import com.garfieldarlene.jira.nextstop.plan.StoredPlan;
import com.garfieldarlene.jira.nextstop.software.JiraSoftware;
import com.garfieldarlene.jira.nextstop.software.JiraSoftwareException;
import com.garfieldarlene.jira.nextstop.software.JiraUsers;
import com.garfieldarlene.jira.nextstop.software.SprintRef;
import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Destination.Kind;
import com.garfieldarlene.jira.nextstop.transfer.IssueResult;
import com.garfieldarlene.jira.nextstop.transfer.IssueResult.Outcome;
import com.garfieldarlene.jira.nextstop.transfer.Target;
import com.garfieldarlene.jira.nextstop.transfer.TransferException;
import com.garfieldarlene.jira.nextstop.transfer.TransferException.Reason;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport.Status;
import com.garfieldarlene.jira.nextstop.transfer.TransferRequest;
import com.garfieldarlene.jira.nextstop.transfer.TransferService;
import org.junit.Before;
import org.junit.Test;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.locks.Lock;
import java.util.function.Supplier;

public class RunServiceTest {

    private static final long BOARD = 1;
    private static final long SPRINT = 10;
    private static final long RUN = 7;
    private static final Instant NOW = Instant.parse("2026-12-29T12:00:00Z");
    private static final SprintRef SOURCE = new SprintRef(SPRINT, "Current", SprintRef.State.ACTIVE, null, false);
    private static final Target BACKLOG = new Target(Kind.BACKLOG, null, null, null, null);
    private static final StoredPlan PLAN = new StoredPlan(5, BOARD, SPRINT, "Current", "me", Instant.EPOCH, NOW, List.of(),
        new Destination(Kind.BACKLOG, null, null));
    private static final TransferRequest REQUEST = PLAN.request();

    private final ApplicationUser user = mock(ApplicationUser.class);
    private final TransferService transfers = mock(TransferService.class);
    private final PlanStore plans = mock(PlanStore.class);
    private final RunStore runs = mock(RunStore.class);
    private final JiraSoftware jira = mock(JiraSoftware.class);
    private final JiraUsers users = mock(JiraUsers.class);
    private final Lock lock = mock(Lock.class);
    private final RunService service = new RunService(transfers, plans, runs, jira, users, sprint -> lock);

    @Before
    public void allowEverything() {
        when(user.getKey()).thenReturn("me");
        when(user.getDisplayName()).thenReturn("Me");
        when(users.active("me")).thenReturn(Optional.of(user));
        when(users.name("me")).thenReturn("Me");
        when(users.as(eq(user), any())).thenAnswer(call -> call.<Supplier<?>>getArgument(1).get());
        when(lock.tryLock()).thenReturn(true);
        when(transfers.requireSource(user, REQUEST)).thenReturn(SOURCE);
        when(transfers.run(user, REQUEST)).thenReturn(report(Status.COMPLETED));
        when(plans.due(NOW)).thenReturn(List.of(PLAN));
        when(runs.start(BOARD, SOURCE, "me")).thenReturn(RUN);
        when(runs.start(PLAN)).thenReturn(Optional.of(RUN));
    }

    @Test
    public void runningNowIsRecordedAndUsesUpThePlan() {
        TransferReport report = service.runNow(user, REQUEST, 5L);
        verify(runs).finish(RUN, RunStatus.COMPLETED, null, report);
        verify(plans).delete(SPRINT, 5);
        verify(lock).unlock();
    }

    @Test
    public void runningNowLeavesASavedPlanThatWasNotUsedOrMovedNothing() {
        service.runNow(user, REQUEST, null);
        when(transfers.run(user, REQUEST)).thenReturn(report(Status.FAILED));
        service.runNow(user, REQUEST, 5L);
        verify(plans, never()).delete(anyLong(), anyLong());
    }

    @Test
    public void runningNowIsRefusedWhileAnotherRunIsBusy() {
        when(lock.tryLock()).thenReturn(false);
        assertEquals(Reason.CONFLICT,
            assertThrows(TransferException.class, () -> service.runNow(user, REQUEST, 5L)).getReason());
        verify(transfers, never()).run(any(), any());
        verify(lock, never()).unlock();
    }

    @Test
    public void refusedRequestsAreNotKeptInTheHistory() {
        when(transfers.run(user, REQUEST)).thenThrow(new TransferException(Reason.INVALID, "No."));
        assertThrows(TransferException.class, () -> service.runNow(user, REQUEST, null));
        verify(runs).discard(RUN);
        verify(lock).unlock();
    }

    @Test
    public void runsADuePlanAsTheUserWhoSavedIt() {
        service.runDue(NOW);
        verify(transfers).run(user, REQUEST);
        verify(runs).finish(eq(RUN), eq(RunStatus.COMPLETED), isNull(), any());
        verify(lock).unlock();
    }

    @Test
    public void doesNotRunAPlanThatWasChangedOrTakenMeanwhile() {
        when(runs.start(PLAN)).thenReturn(Optional.empty());
        service.runDue(NOW);
        verify(transfers, never()).run(any(), any());
    }

    @Test
    public void triesAgainLaterWhileTheSprintIsBusy() {
        when(lock.tryLock()).thenReturn(false);
        service.runDue(NOW);
        verify(runs, never()).start(any());
    }

    @Test
    public void recordsWhyThePlanOfAUserWithoutAccessDidNotRun() {
        when(users.active("me")).thenReturn(Optional.empty());
        service.runDue(NOW);
        verify(transfers, never()).run(any(), any());
        verify(runs).finish(eq(RUN), eq(RunStatus.NOT_RUN), contains("can no longer use Jira Software"), isNull());
    }

    @Test
    public void recordsWhyAPlanWasRefused() {
        when(transfers.requireSource(user, REQUEST)).thenThrow(new TransferException(Reason.INVALID, "Closed."));
        service.runDue(NOW);
        verify(transfers, never()).run(any(), any());
        verify(runs).finish(RUN, RunStatus.NOT_RUN, "Refused for Me: Closed.", null);
    }

    @Test
    public void keepsThePlanWhileJiraSoftwareIsStarting() {
        when(transfers.requireSource(user, REQUEST)).thenThrow(new JiraSoftwareException("Not yet."));
        service.runDue(NOW);
        verify(runs, never()).start(any());
        verify(lock).unlock();
    }

    @Test
    public void oneProblemDoesNotStopTheOtherPlans() {
        StoredPlan broken = new StoredPlan(4, BOARD, 9, "Other", "me", Instant.EPOCH, NOW, List.of(), PLAN.rest());
        when(plans.due(NOW)).thenReturn(List.of(broken, PLAN));
        doThrow(new IllegalStateException("boom")).when(runs).start(broken);
        service.runDue(NOW);
        verify(transfers).run(user, REQUEST);
    }

    @Test
    public void anUnexpectedErrorIsRecordedAsFailure() {
        when(transfers.run(user, REQUEST)).thenThrow(new IllegalStateException("boom"));
        service.runDue(NOW);
        verify(runs).finish(RUN, RunStatus.FAILED, RunService.UNEXPECTED, null);
    }

    @Test
    public void historyHidesIssuesTheUserCannotSee() {
        when(runs.find(RUN)).thenReturn(Optional.of(run(RunStatus.PARTIALLY_COMPLETED)));
        when(jira.summary(user, "A-1")).thenReturn(Optional.of("Mine"));
        when(jira.summary(user, "A-2")).thenReturn(Optional.empty());

        Run run = service.find(user, BOARD, RUN);

        assertEquals(List.of("Mine"), run.issues().stream().map(RunIssue::summary).toList());
        assertEquals(1 + 3, run.hiddenIssues());
        assertEquals(List.of(1L, 1L), List.of(run.moved(), run.notMoved()));
        assertEquals(Reason.NOT_FOUND,
            assertThrows(TransferException.class, () -> service.find(user, 2, RUN)).getReason());
    }

    @Test
    public void onlyBoardAdministratorsSeeTheHistory() {
        doThrow(new TransferException(Reason.FORBIDDEN, "No.")).when(transfers).requireBoardAdmin(user, BOARD);
        assertThrows(TransferException.class, () -> service.latest(user, BOARD));
        assertThrows(TransferException.class, () -> service.find(user, BOARD, RUN));
        verify(runs, never()).latest(anyLong(), org.mockito.ArgumentMatchers.anyInt());
    }

    @Test
    public void recognisesRunsThatWereCutOff() {
        when(runs.find(RUN)).thenReturn(Optional.of(run(RunStatus.RUNNING)));
        service.find(user, BOARD, RUN);
        verify(runs).finish(RUN, RunStatus.INTERRUPTED, null, null);
    }

    @Test
    public void aRunThatIsStillBusyIsNotCutOff() {
        when(lock.tryLock()).thenReturn(false);
        when(runs.find(RUN)).thenReturn(Optional.of(run(RunStatus.RUNNING)));
        assertEquals(RunStatus.RUNNING, service.find(user, BOARD, RUN).status());
        verify(runs, never()).finish(anyLong(), any(), any(), any());
    }

    @Test
    public void storedResultsReadBackWithoutSummaries() {
        RunJson read = RunJson.read(RunJson.write(report(Status.COMPLETED)));
        assertEquals(List.of(BACKLOG), read.targets());
        assertEquals(List.of(new RunIssue("A-1", null, 0, Outcome.FAILED, "Why")), read.issues());
        assertNull(read.issues().get(0).summary());
    }

    private static StoredRun run(RunStatus status) {
        return new StoredRun(RUN, BOARD, SPRINT, "Current", "me", NOW, NOW, NOW, status, null, List.of(BACKLOG),
            List.of(new RunIssue("A-1", null, 0, Outcome.MOVED, null), new RunIssue("A-2", null, 0, Outcome.FAILED, "Why")), 3);
    }

    private static TransferReport report(Status status) {
        return new TransferReport(status, SOURCE, null, List.of(BACKLOG),
            List.of(new IssueResult("A-1", "Secret", "To Do", null, null, null, 0, Outcome.FAILED, "Why")), 0, List.of());
    }
}
