package com.garfieldarlene.jira.nextstop.plan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.software.SprintRef;
import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Destination.Kind;
import com.garfieldarlene.jira.nextstop.transfer.Move;
import com.garfieldarlene.jira.nextstop.transfer.Target;
import com.garfieldarlene.jira.nextstop.transfer.TransferException;
import com.garfieldarlene.jira.nextstop.transfer.TransferException.Reason;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport.Status;
import com.garfieldarlene.jira.nextstop.transfer.TransferService;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Optional;

public class PlanServiceTest {

    private static final long BOARD = 1;
    private static final long SPRINT = 10;
    private static final Destination NEXT = new Destination(Kind.SPRINT, BOARD, 20L);
    private static final Destination BACKLOG = new Destination(Kind.BACKLOG, null, null);
    private static final PlanContent CONTENT = new PlanContent(4L, List.of(new Move(NEXT, List.of("A-1", "A-2"))), BACKLOG);

    private final ApplicationUser user = mock(ApplicationUser.class);
    private final TransferService transfers = mock(TransferService.class);
    private final PlanStore store = mock(PlanStore.class);
    private final PlanService service = new PlanService(transfers, store);

    @Before
    public void allowEverything() {
        when(user.getKey()).thenReturn("me");
        report(Status.PREVIEW, new Target(Kind.SPRINT, BOARD, 20L, "Next", null));
        when(store.save(anyLong(), any(), any())).thenReturn(true);
        when(store.delete(anyLong(), anyLong())).thenReturn(true);
        when(store.find(SPRINT)).thenReturn(Optional.of(new SavedPlan(5, "Me", "now", CONTENT.moves(), BACKLOG)));
    }

    @Test
    public void savesAPlanThatCouldRun() {
        assertEquals(5, service.save(user, BOARD, SPRINT, CONTENT).revision());
        verify(store).save(SPRINT, CONTENT, "me");
    }

    @Test
    public void refusesToSaveAPlanWithAnUnusableDestination() {
        report(Status.PREVIEW, new Target(Kind.SPRINT, BOARD, 20L, null, "Not yours."));
        assertRefused(Reason.INVALID, () -> service.save(user, BOARD, SPRINT, CONTENT));
        verify(store, never()).save(anyLong(), any(), any());
    }

    @Test
    public void refusesToSaveAPlanThatMovesNothing() {
        report(Status.PREVIEW);
        assertRefused(Reason.INVALID, () -> service.save(user, BOARD, SPRINT, new PlanContent(null, null, null)));
        assertRefused(Reason.INVALID, () -> service.save(user, BOARD, SPRINT, null));
        verify(store, never()).save(anyLong(), any(), any());
    }

    @Test
    public void reportsThatSomeoneElseWasFaster() {
        when(store.save(anyLong(), any(), any())).thenReturn(false);
        when(store.delete(anyLong(), anyLong())).thenReturn(false);
        assertRefused(Reason.CONFLICT, () -> service.save(user, BOARD, SPRINT, CONTENT));
        assertRefused(Reason.CONFLICT, () -> service.delete(user, BOARD, SPRINT, 4));
    }

    @Test
    public void onlyShowsAndDeletesPlansOfSprintsTheUserManages() {
        when(transfers.requireSource(user, BOARD, SPRINT)).thenThrow(new TransferException(Reason.FORBIDDEN, "No."));
        assertRefused(Reason.FORBIDDEN, () -> service.find(user, BOARD, SPRINT));
        assertRefused(Reason.FORBIDDEN, () -> service.delete(user, BOARD, SPRINT, 5));
        verify(store, never()).find(anyLong());
        verify(store, never()).delete(anyLong(), anyLong());
    }

    @Test
    public void aRunUsesUpThePlanItCameFrom() {
        report(Status.PARTIALLY_COMPLETED);
        service.run(user, null, null);
        verify(store, never()).delete(anyLong(), anyLong());
        service.run(user, null, 5L);
        verify(store).delete(SPRINT, 5);
    }

    @Test
    public void aFailedRunKeepsThePlan() {
        report(Status.FAILED);
        service.run(user, null, 5L);
        verify(store, never()).delete(anyLong(), anyLong());
    }

    @Test
    public void storedPlansReadBackUnchanged() {
        String json = PlanJson.write(CONTENT.moves(), CONTENT.rest());
        assertEquals(CONTENT.moves(), PlanJson.moves(json));
        assertEquals(BACKLOG, PlanJson.rest(json));
    }

    private void report(Status status, Target... targets) {
        TransferReport report = new TransferReport(status, new SprintRef(SPRINT, "Current", SprintRef.State.ACTIVE, null, false),
            null, List.of(targets), List.of(), 0, List.of());
        when(transfers.preview(any(), any())).thenReturn(report);
        when(transfers.run(any(), any())).thenReturn(report);
    }

    private static void assertRefused(Reason reason, org.junit.function.ThrowingRunnable action) {
        assertEquals(reason, assertThrows(TransferException.class, action).getReason());
    }
}
