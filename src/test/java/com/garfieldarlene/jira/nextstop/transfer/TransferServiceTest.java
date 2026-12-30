package com.garfieldarlene.jira.nextstop.transfer;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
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
import com.garfieldarlene.jira.nextstop.transfer.Destination.Kind;
import com.garfieldarlene.jira.nextstop.transfer.IssueResult.Outcome;
import com.garfieldarlene.jira.nextstop.transfer.TransferException.Reason;
import org.junit.Before;
import org.junit.Test;

import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

public class TransferServiceTest {

    private static final long SOURCE_BOARD = 1;
    private static final long DESTINATION_BOARD = 2;
    private static final long SOURCE = 10;
    private static final long DESTINATION = 20;
    private static final long LATER = 30;
    private static final Destination NEXT = new Destination(Kind.SPRINT, DESTINATION_BOARD, DESTINATION);
    private static final Destination AFTER_NEXT = new Destination(Kind.SPRINT, DESTINATION_BOARD, LATER);
    private static final Destination BACKLOG = new Destination(Kind.BACKLOG, null, null);
    /** Everything to the next sprint. */
    private static final TransferRequest REQUEST = plan(NEXT);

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
            .thenReturn(List.of(new SprintRef(DESTINATION, "Next", State.FUTURE, null, false),
                new SprintRef(LATER, "After next", State.FUTURE, null, false)));
        when(jira.incompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(List.of(first, second));
        when(jira.countAllIncompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(2L);
        when(jira.issuesOnBoard(user, DESTINATION_BOARD, List.of(101L, 102L))).thenReturn(Set.of(101L, 102L));
        when(jira.estimates(user, SOURCE_BOARD, List.of(first, second))).thenReturn(Estimates.NONE);
        when(jira.estimates(user, SOURCE_BOARD, List.of())).thenReturn(Estimates.NONE);
        when(jira.isInSprint(eq(user), anyLong(), anyLong())).thenReturn(true);
        when(jira.moveIssue(eq(user), anyLong(), anyLong())).thenReturn(Optional.empty());
        when(jira.moveIssueToBacklog(eq(user), anyLong())).thenReturn(Optional.empty());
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
    public void requiresAdministratorOfTheSourceBoardAndSprint() {
        when(jira.canAdministerBoard(user, SOURCE_BOARD)).thenReturn(false);
        assertRefused(Reason.FORBIDDEN, REQUEST);
        when(jira.canAdministerBoard(user, SOURCE_BOARD)).thenReturn(true);
        when(jira.canManageSprint(user, SOURCE)).thenReturn(false);
        assertRefused(Reason.FORBIDDEN, REQUEST);
    }

    @Test
    public void movesNothingToADestinationTheUserMayNotManage() {
        when(jira.canAdministerBoard(user, DESTINATION_BOARD)).thenReturn(false);
        assertDestinationUnusable(REQUEST);
        when(jira.canAdministerBoard(user, DESTINATION_BOARD)).thenReturn(true);
        when(jira.canManageSprint(user, DESTINATION)).thenReturn(false);
        assertDestinationUnusable(REQUEST);
    }

    @Test
    public void movesNothingToADestinationThatDoesNotExist() {
        assertDestinationUnusable(plan(new Destination(Kind.SPRINT, 99L, DESTINATION)));
        assertDestinationUnusable(plan(new Destination(Kind.SPRINT, DESTINATION_BOARD, 99L)));
    }

    @Test
    public void refusesUnknownSources() {
        assertRefused(Reason.NOT_FOUND, new TransferRequest(99L, SOURCE, null, NEXT));
        assertRefused(Reason.INVALID, new TransferRequest(SOURCE_BOARD, 99L, null, NEXT));
    }

    @Test
    public void refusesIncompleteOrContradictoryPlans() {
        assertRefused(Reason.INVALID, null);
        assertRefused(Reason.INVALID, new TransferRequest(SOURCE_BOARD, null, null, NEXT));
        assertRefused(Reason.INVALID, plan(new Destination(null, null, null)));
        assertRefused(Reason.INVALID, plan(new Destination(Kind.SPRINT, DESTINATION_BOARD, null)));
        assertRefused(Reason.INVALID, plan(new Destination(Kind.SPRINT, SOURCE_BOARD, SOURCE)));
        assertRefused(Reason.INVALID, plan(null, new Move(null, List.of("A-1"))));
        assertRefused(Reason.INVALID, plan(null, move(NEXT)));
        assertRefused(Reason.INVALID, plan(null, move(NEXT, "A-1"), move(BACKLOG, "A-1")));
        assertRefused(Reason.INVALID, plan(null, move(NEXT, "A".repeat(256))));
    }

    @Test
    public void sourceSprintMustBeActive() {
        sourceSprint(State.FUTURE, false);

        assertRefused(Reason.INVALID, REQUEST);
    }

    @Test
    public void sendsIssuesToSeveralDestinationsInOneRun() {
        Issue third = issue(103, "A-3");
        List<Long> ids = List.of(101L, 102L, 103L);
        when(jira.incompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(List.of(first, second, third));
        when(jira.countAllIncompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(3L);
        when(jira.estimates(user, SOURCE_BOARD, List.of(first, second, third))).thenReturn(Estimates.NONE);
        when(jira.issuesOnBoard(user, DESTINATION_BOARD, ids)).thenReturn(Set.copyOf(ids));
        leavesSprintWhenMovedToBacklog(103);

        TransferReport report = service.run(user, plan(BACKLOG, move(NEXT, "A-1"), move(AFTER_NEXT, "A-2")));

        assertEquals(TransferReport.Status.COMPLETED, report.status());
        assertEquals(List.of(0, 1, 2), report.issues().stream().map(IssueResult::target).toList());
        assertEquals(Arrays.asList("Next", "After next", null), report.targets().stream().map(Target::name).toList());
        verify(jira).moveIssue(user, 101, DESTINATION);
        verify(jira).moveIssue(user, 102, LATER);
        verify(jira).moveIssueToBacklog(user, 103);
    }

    @Test
    public void movesOnlyTheChosenIssuesWhenTheRestStays() {
        TransferReport report = service.run(user, plan(null, move(NEXT, "A-2")));

        assertEquals(TransferReport.Status.COMPLETED, report.status());
        assertEquals(List.of(Outcome.STAYS, Outcome.MOVED), outcomes(report));
        assertNull(report.issues().get(0).target());
        verify(jira, never()).moveIssue(user, 101, DESTINATION);
    }

    @Test
    public void anIssueCanStayWhileTheRestMoves() {
        TransferReport report = service.run(user, plan(NEXT, move(Destination.STAY, "A-1", "X-9")));

        assertEquals(TransferReport.Status.COMPLETED, report.status());
        assertEquals(List.of(Outcome.STAYS, Outcome.MOVED), outcomes(report));
    }

    @Test
    public void oneUnusableDestinationDoesNotStopTheOtherMoves() {
        Destination closed = new Destination(Kind.SPRINT, DESTINATION_BOARD, 99L);

        TransferReport report = service.run(user, plan(NEXT, move(closed, "A-1")));

        assertEquals(TransferReport.Status.PARTIALLY_COMPLETED, report.status());
        assertEquals(List.of(Outcome.SKIPPED, Outcome.MOVED), outcomes(report));
        assertEquals(report.targets().get(0).problem(), report.issues().get(0).message());
    }

    @Test
    public void theBacklogNeedsNoBoardFilterButStillPermissionToEdit() {
        when(jira.issuesOnBoard(eq(user), anyLong(), any())).thenReturn(Set.of());
        when(jira.canMoveIssue(user, first)).thenReturn(false);

        assertEquals(List.of(Outcome.SKIPPED, Outcome.READY), outcomes(service.preview(user, plan(BACKLOG))));
    }

    @Test
    public void doesNotClaimAnIssueReachedTheBacklogIfItIsStillInTheSprint() {
        TransferReport report = service.run(user, plan(BACKLOG));

        assertEquals(TransferReport.Status.FAILED, report.status());
        assertEquals(TransferService.NOT_CONFIRMED, report.issues().get(0).message());
    }

    @Test
    public void choosingAnIssueDoesNotBypassTheChecks() {
        when(jira.canMoveIssue(user, first)).thenReturn(false);

        TransferReport report = service.run(user, plan(null, move(NEXT, "A-1")));

        assertEquals(TransferReport.Status.FAILED, report.status());
        assertEquals(List.of(Outcome.SKIPPED, Outcome.STAYS), outcomes(report));
        verifyNothingMoved();
    }

    @Test
    public void reportsChosenIssuesThatAreNotInTheSprint() {
        TransferReport report = service.run(user, plan(null, move(NEXT, "A-1", "X-9", "A-1")));

        assertEquals(TransferReport.Status.PARTIALLY_COMPLETED, report.status());
        assertEquals(List.of(Outcome.MOVED, Outcome.STAYS, Outcome.SKIPPED), outcomes(report));
        assertEquals(TransferService.NOT_FOUND, report.issues().get(2).message());
    }

    @Test
    public void hiddenIssuesOnlyMatterWhenTheRestMoves() {
        when(jira.countAllIncompleteIssues(user, SOURCE, SOURCE_BOARD)).thenReturn(5L);

        assertEquals(TransferReport.Status.COMPLETED,
            service.run(user, plan(null, move(NEXT, "A-1"))).status());
    }

    @Test
    public void aPlanWithoutDestinationsCanBePreviewedButNotRun() {
        assertEquals(List.of(Outcome.STAYS, Outcome.STAYS), outcomes(service.preview(user, plan(null))));
        assertEquals(Reason.INVALID,
            assertThrows(TransferException.class, () -> service.run(user, plan(null))).getReason());
        verifyNothingMoved();
    }

    private static TransferRequest plan(Destination rest, Move... moves) {
        return new TransferRequest(SOURCE_BOARD, SOURCE, List.of(moves), rest);
    }

    private static Move move(Destination destination, String... keys) {
        return new Move(destination, List.of(keys));
    }

    private void leavesSprintWhenMovedToBacklog(long issueId) {
        when(jira.moveIssueToBacklog(user, issueId)).thenAnswer(call -> {
            when(jira.isInSprint(user, issueId, SOURCE)).thenReturn(false);
            return Optional.empty();
        });
    }

    private void assertDestinationUnusable(TransferRequest request) {
        TransferReport report = service.run(user, request);
        assertEquals(TransferReport.Status.FAILED, report.status());
        assertEquals(List.of(Outcome.SKIPPED, Outcome.SKIPPED), outcomes(report));
        assertNotNull(report.targets().get(0).problem());
        verifyNothingMoved();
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
        verify(jira, never()).moveIssueToBacklog(any(), anyLong());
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
