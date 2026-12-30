package com.garfieldarlene.jira.nextstop.plan;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.software.BoardRef;
import com.garfieldarlene.jira.nextstop.software.JiraUsers;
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
import org.mockito.ArgumentCaptor;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

public class PlanServiceTest {

    private static final long BOARD = 1;
    private static final long SPRINT = 10;
    private static final Destination NEXT = new Destination(Kind.SPRINT, BOARD, 20L);
    private static final Destination BACKLOG = new Destination(Kind.BACKLOG, null, null);
    private static final PlanContent CONTENT = new PlanContent(4L, null, List.of(new Move(NEXT, List.of("A-1", "A-2"))), BACKLOG);

    private final ApplicationUser user = mock(ApplicationUser.class);
    private final TransferService transfers = mock(TransferService.class);
    private final PlanStore store = mock(PlanStore.class);
    private final PlanService service = new PlanService(transfers, store, mock(JiraUsers.class));

    @Before
    public void allowEverything() {
        when(user.getKey()).thenReturn("me");
        report(Status.PREVIEW, new Target(Kind.SPRINT, BOARD, 20L, "Next", null));
        when(store.save(any(), any())).thenReturn(true);
        when(store.delete(anyLong(), anyLong())).thenReturn(true);
        when(store.find(SPRINT)).thenReturn(Optional.of(stored(BOARD)));
    }

    @Test
    public void savesAPlanThatCouldRun() {
        assertEquals(5, service.save(user, BOARD, SPRINT, CONTENT).revision());
        StoredPlan plan = saved();
        assertEquals("me", plan.userKey());
        assertEquals("Current", plan.sprintName());
        assertEquals(CONTENT.moves(), plan.moves());
        assertNull(plan.runAt());
    }

    @Test
    public void refusesToSaveAPlanWithAnUnusableDestination() {
        report(Status.PREVIEW, new Target(Kind.SPRINT, BOARD, 20L, null, "Not yours."));
        assertRefused(Reason.INVALID, () -> service.save(user, BOARD, SPRINT, CONTENT));
        verify(store, never()).save(any(), any());
    }

    @Test
    public void refusesToSaveAPlanThatMovesNothing() {
        report(Status.PREVIEW);
        assertRefused(Reason.INVALID, () -> service.save(user, BOARD, SPRINT, new PlanContent(null, null, null, null)));
        assertRefused(Reason.INVALID, () -> service.save(user, BOARD, SPRINT, null));
        verify(store, never()).save(any(), any());
    }

    @Test
    public void reportsThatSomeoneElseWasFaster() {
        when(store.save(any(), any())).thenReturn(false);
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
    public void schedulesAPlanInAnyTimeZone() {
        String inAnHour = OffsetDateTime.now(ZoneOffset.ofHours(-7)).plusHours(1).toString();
        service.save(user, BOARD, SPRINT, new PlanContent(4L, inAnHour, CONTENT.moves(), BACKLOG));
        assertEquals(OffsetDateTime.parse(inAnHour).toInstant(), saved().runAt());
    }

    @Test
    public void refusesTimesThatPassedOrAreUnclear() {
        for (String time : List.of(Instant.now().minusSeconds(5).toString(), "2099-01-01T10:00", "tomorrow", "")) {
            assertRefused(Reason.INVALID,
                () -> service.save(user, BOARD, SPRINT, new PlanContent(4L, time, CONTENT.moves(), BACKLOG)));
        }
        verify(store, never()).save(any(), any());
    }

    @Test
    public void listsOnlyTheScheduledPlansOfTheUsersBoards() {
        when(store.scheduled()).thenReturn(List.of(stored(BOARD), stored(2)));
        when(transfers.boards(user)).thenReturn(List.of(new BoardRef(BOARD, "Mine")));
        assertEquals(List.of(BOARD), service.scheduled(user).stream().map(SavedPlan::boardId).toList());
    }

    @Test
    public void storedPlansReadBackUnchanged() {
        String json = PlanJson.write(CONTENT.moves(), CONTENT.rest());
        assertEquals(CONTENT.moves(), PlanJson.moves(json));
        assertEquals(BACKLOG, PlanJson.rest(json));
    }

    private StoredPlan saved() {
        ArgumentCaptor<StoredPlan> plan = ArgumentCaptor.forClass(StoredPlan.class);
        verify(store).save(plan.capture(), eq(4L));
        return plan.getValue();
    }

    private static StoredPlan stored(long board) {
        return new StoredPlan(5, board, SPRINT, "Current", "me", Instant.EPOCH, null, CONTENT.moves(), BACKLOG);
    }

    private void report(Status status, Target... targets) {
        TransferReport report = new TransferReport(status, new SprintRef(SPRINT, "Current", SprintRef.State.ACTIVE, null, false),
            null, List.of(targets), List.of(), 0, List.of());
        when(transfers.preview(any(), any())).thenReturn(report);
    }

    private static void assertRefused(Reason reason, org.junit.function.ThrowingRunnable action) {
        assertEquals(reason, assertThrows(TransferException.class, action).getReason());
    }
}
