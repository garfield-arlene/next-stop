package com.garfieldarlene.jira.nextstop.transfer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.priority.Priority;
import com.atlassian.jira.issue.status.Status;
import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.software.BoardRef;
import com.garfieldarlene.jira.nextstop.software.Estimates;
import com.garfieldarlene.jira.nextstop.software.JiraSoftware;
import com.garfieldarlene.jira.nextstop.software.SprintRef;
import com.garfieldarlene.jira.nextstop.software.SprintRef.State;
import com.garfieldarlene.jira.nextstop.transfer.IssueResult.Outcome;
import com.garfieldarlene.jira.nextstop.transfer.TransferException.Reason;
import org.junit.Before;
import org.junit.Test;

import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public class TransferServiceTest {

    private static final long SOURCE_BOARD = 1;
    private static final long DESTINATION_BOARD = 2;
    private static final long SOURCE = 10;
    private static final long DESTINATION = 20;
    private static final TransferRequest REQUEST =
        new TransferRequest(SOURCE_BOARD, SOURCE, DESTINATION_BOARD, DESTINATION, null);

    private final ApplicationUser user = mock(ApplicationUser.class);
    private final JiraSoftware jira = mock(JiraSoftware.class);
    private final TransferService service = new TransferService(jira);

    private final Issue first = issue(101, "A-1");
    private final Issue second = issue(102, "A-2");

    @Before
    public void allowEverything() {
        when(jira.board(user, SOURCE_BOARD)).thenReturn(Optional.of(new BoardRef(SOURCE_BOARD, "Source")));
        when(jira.board(user, DESTINATION_BOARD)).thenReturn(Optional.of(new BoardRef(DESTINATION_BOARD, "Target")));
        when(jira.canAdministerBoard(eq(user), anyLong())).thenReturn(true);
        when(jira.canManageSprint(eq(user), anyLong())).thenReturn(true);
        when(jira.canMoveIssue(eq(user), any())).thenReturn(true);
        sourceSprint(State.ACTIVE, false);
        when(jira.openSprints(user, DESTINATION_BOARD))
            .thenReturn(List.of(new SprintRef(DESTINATION, "Next", State.FUTURE, null, false)));
        when(jira.incompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(List.of(first, second));
        when(jira.countAllIncompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(2L);
        when(jira.issuesOnBoard(user, DESTINATION_BOARD, List.of(101L, 102L))).thenReturn(Set.of(101L, 102L));
        when(jira.estimates(user, SOURCE_BOARD, List.of(first, second))).thenReturn(Estimates.NONE);
        when(jira.estimates(user, SOURCE_BOARD, List.of())).thenReturn(Estimates.NONE);
        when(jira.isInSprint(eq(user), anyLong(), anyLong())).thenReturn(true);
        when(jira.moveIssue(eq(user), anyLong(), anyLong())).thenReturn(Optional.empty());
    }

    @Test
    public void previewListsIssuesWithoutMovingThem() {
        TransferReport report = service.preview(user, REQUEST);

        assertEquals(TransferReport.Status.PREVIEW, report.status());
        assertEquals(List.of(Outcome.READY, Outcome.READY), outcomes(report));
        assertTrue(report.warnings().isEmpty());
        verifyNothingMoved();
    }

    @Test
    public void reportsPriorityAndEstimateBeforeAndAfterTheMove() {
        Priority high = mock(Priority.class);
        when(high.getName()).thenReturn("High");
        when(high.getSequence()).thenReturn(2L);
        when(first.getPriority()).thenReturn(high);
        when(jira.estimates(user, SOURCE_BOARD, List.of(first, second)))
            .thenReturn(new Estimates("Story Points", Map.of(101L, 5.0)));

        for (TransferReport report : List.of(service.preview(user, REQUEST), service.run(user, REQUEST))) {
            assertEquals("Story Points", report.estimateName());
            assertEquals("High", report.issues().get(0).priority());
            assertEquals(Long.valueOf(2), report.issues().get(0).priorityOrder());
            assertEquals(Double.valueOf(5), report.issues().get(0).estimate());
            assertNull(report.issues().get(1).priority());
            assertNull(report.issues().get(1).estimate());
        }
    }

    @Test
    public void runMovesEveryIssue() {
        TransferReport report = service.run(user, REQUEST);

        assertEquals(TransferReport.Status.COMPLETED, report.status());
        verify(jira).moveIssue(user, 101, DESTINATION);
        verify(jira).moveIssue(user, 102, DESTINATION);
    }

    @Test
    public void runSkipsIneligibleIssuesAndMovesTheRest() {
        when(jira.canMoveIssue(user, first)).thenReturn(false);

        TransferReport report = service.run(user, REQUEST);

        assertEquals(TransferReport.Status.PARTIALLY_COMPLETED, report.status());
        assertEquals(List.of(Outcome.SKIPPED, Outcome.MOVED), outcomes(report));
        assertEquals(TransferService.NOT_EDITABLE, report.issues().get(0).message());
        verify(jira, never()).moveIssue(user, 101, DESTINATION);
    }

    @Test
    public void skipsIssuesOutsideTheDestinationBoardFilter() {
        when(jira.issuesOnBoard(user, DESTINATION_BOARD, List.of(101L, 102L))).thenReturn(Set.of(102L));

        TransferReport report = service.preview(user, REQUEST);

        assertEquals(List.of(Outcome.SKIPPED, Outcome.READY), outcomes(report));
        assertEquals(TransferService.NOT_ON_BOARD, report.issues().get(0).message());
    }

    @Test
    public void oneFailureDoesNotStopTheOthers() {
        when(jira.moveIssue(user, 101, DESTINATION)).thenThrow(new IllegalStateException("boom"));

        TransferReport report = service.run(user, REQUEST);

        assertEquals(TransferReport.Status.PARTIALLY_COMPLETED, report.status());
        assertEquals(List.of(Outcome.FAILED, Outcome.MOVED), outcomes(report));
    }

    @Test
    public void reportsJirasReasonWhenItRefusesAMove() {
        when(jira.moveIssue(eq(user), anyLong(), anyLong())).thenReturn(Optional.of("Field is required."));

        TransferReport report = service.run(user, REQUEST);

        assertEquals(TransferReport.Status.FAILED, report.status());
        assertEquals("Field is required.", report.issues().get(0).message());
    }

    @Test
    public void doesNotClaimAMoveThatDidNotHappen() {
        when(jira.isInSprint(user, 101, DESTINATION)).thenReturn(false);

        TransferReport report = service.run(user, REQUEST);

        assertEquals(List.of(Outcome.FAILED, Outcome.MOVED), outcomes(report));
        assertEquals(TransferService.NOT_CONFIRMED, report.issues().get(0).message());
    }

    @Test
    public void leavesIssuesAloneThatLeftTheSourceSprintMeanwhile() {
        when(jira.isInSprint(user, 101, SOURCE)).thenReturn(false);

        TransferReport report = service.run(user, REQUEST);

        assertEquals(List.of(Outcome.SKIPPED, Outcome.MOVED), outcomes(report));
        verify(jira, never()).moveIssue(user, 101, DESTINATION);
    }

    @Test
    public void hiddenIssuesAreCountedAndKeepTheRunFromBeingComplete() {
        when(jira.countAllIncompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(5L);

        TransferReport report = service.run(user, REQUEST);

        assertEquals(3, report.hiddenIssues());
        assertEquals(1, report.warnings().size());
        assertEquals(TransferReport.Status.PARTIALLY_COMPLETED, report.status());
    }

    @Test
    public void emptySprintHasNothingToMove() {
        when(jira.incompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(List.of());
        when(jira.countAllIncompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(0L);

        assertEquals(TransferReport.Status.NOTHING_TO_MOVE, service.run(user, REQUEST).status());
    }

    @Test
    public void warnsWhenJiraWillCloseTheSprintItself() {
        sourceSprint(State.ACTIVE, true);

        assertEquals(1, service.preview(user, REQUEST).warnings().size());
    }

    @Test
    public void requiresAdministratorOfBothBoards() {
        for (long board : new long[] {SOURCE_BOARD, DESTINATION_BOARD}) {
            when(jira.canAdministerBoard(user, board)).thenReturn(false);
            assertRefused(Reason.FORBIDDEN, REQUEST);
            when(jira.canAdministerBoard(user, board)).thenReturn(true);
        }
    }

    @Test
    public void requiresPermissionToManageBothSprints() {
        for (long sprint : new long[] {SOURCE, DESTINATION}) {
            when(jira.canManageSprint(user, sprint)).thenReturn(false);
            assertRefused(Reason.FORBIDDEN, REQUEST);
            when(jira.canManageSprint(user, sprint)).thenReturn(true);
        }
    }

    @Test
    public void refusesUnknownBoardsAndSprints() {
        assertRefused(Reason.NOT_FOUND, new TransferRequest(99L, SOURCE, DESTINATION_BOARD, DESTINATION, null));
        assertRefused(Reason.INVALID, new TransferRequest(SOURCE_BOARD, 99L, DESTINATION_BOARD, DESTINATION, null));
        assertRefused(Reason.INVALID, new TransferRequest(SOURCE_BOARD, SOURCE, DESTINATION_BOARD, 99L, null));
    }

    @Test
    public void refusesIncompleteOrPointlessRequests() {
        assertRefused(Reason.INVALID, null);
        assertRefused(Reason.INVALID, new TransferRequest(SOURCE_BOARD, SOURCE, DESTINATION_BOARD, null, null));
        assertRefused(Reason.INVALID, new TransferRequest(SOURCE_BOARD, SOURCE, SOURCE_BOARD, SOURCE, null));
    }

    @Test
    public void sourceSprintMustBeActive() {
        sourceSprint(State.FUTURE, false);

        assertRefused(Reason.INVALID, REQUEST);
    }

    @Test
    public void runMovesOnlySelectedIssues() {
        TransferReport report = service.run(user, select("A-2"));

        assertEquals(TransferReport.Status.COMPLETED, report.status());
        assertEquals(List.of(Outcome.NOT_SELECTED, Outcome.MOVED), outcomes(report));
        verify(jira, never()).moveIssue(user, 101, DESTINATION);
    }

    @Test
    public void selectingAnIssueDoesNotBypassTheChecks() {
        when(jira.canMoveIssue(user, first)).thenReturn(false);

        TransferReport report = service.run(user, select("A-1"));

        assertEquals(TransferReport.Status.FAILED, report.status());
        assertEquals(List.of(Outcome.SKIPPED, Outcome.NOT_SELECTED), outcomes(report));
        verifyNothingMoved();
    }

    @Test
    public void reportsSelectedIssuesThatAreNotInTheSprint() {
        TransferReport report = service.run(user, select("A-1", "X-9", "A-1"));

        assertEquals(TransferReport.Status.PARTIALLY_COMPLETED, report.status());
        assertEquals(List.of(Outcome.MOVED, Outcome.NOT_SELECTED, Outcome.SKIPPED), outcomes(report));
        assertEquals(TransferService.NOT_FOUND, report.issues().get(2).message());
    }

    @Test
    public void refusesAnEmptySelection() {
        assertEquals(Reason.INVALID,
            assertThrows(TransferException.class, () -> service.run(user, select())).getReason());
        verifyNothingMoved();
    }

    private static TransferRequest select(String... keys) {
        return new TransferRequest(SOURCE_BOARD, SOURCE, DESTINATION_BOARD, DESTINATION, List.of(keys));
    }

    private void sourceSprint(State state, boolean autoManaged) {
        when(jira.openSprints(user, SOURCE_BOARD))
            .thenReturn(List.of(new SprintRef(SOURCE, "Current", state, null, autoManaged)));
    }

    private void assertRefused(Reason reason, TransferRequest request) {
        assertEquals(reason,
            assertThrows(TransferException.class, () -> service.preview(user, request)).getReason());
        assertEquals(reason,
            assertThrows(TransferException.class, () -> service.run(user, request)).getReason());
        verifyNothingMoved();
    }

    private void verifyNothingMoved() {
        verify(jira, never()).moveIssue(any(), anyLong(), anyLong());
    }

    private static List<Outcome> outcomes(TransferReport report) {
        return report.issues().stream().map(IssueResult::outcome).toList();
    }

    private static Issue issue(long id, String key) {
        Issue issue = mock(Issue.class);
        Status status = mock(Status.class);
        when(status.getName()).thenReturn("To Do");
        when(issue.getId()).thenReturn(id);
        when(issue.getKey()).thenReturn(key);
        when(issue.getSummary()).thenReturn("Summary of " + key);
        when(issue.getStatus()).thenReturn(status);
        return issue;
    }
}
