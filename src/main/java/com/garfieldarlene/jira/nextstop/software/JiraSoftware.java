package com.garfieldarlene.jira.nextstop.software;

import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.user.ApplicationUser;

import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.Set;

/**
 * Everything Next Stop asks of Jira Software.
 *
 * <p>Jira Software's Java services are internal and tied to its version, so this interface is the
 * only place the rest of the plugin meets them. Every call acts as the given user; nothing here
 * raises that user's permissions.
 */
public interface JiraSoftware {

    /** Sprint boards the user can see and administer, sorted by name. */
    List<BoardRef> administeredBoards(ApplicationUser user);

    /** The board, if it exists, uses sprints and is visible to the user. */
    Optional<BoardRef> board(ApplicationUser user, long boardId);

    /** Whether Jira lets the user configure the board: its administrators and Jira administrators. */
    boolean canAdministerBoard(ApplicationUser user, long boardId);

    /** Active and future sprints shown on the board, including those that started on another board. */
    List<SprintRef> openSprints(ApplicationUser user, long boardId);

    /** Whether the user may manage the sprint, judged by the board the sprint was created on. */
    boolean canManageSprint(ApplicationUser user, long sprintId);

    /**
     * Issues in the sprint that the user can see and that are not in the board's done column.
     *
     * <p>The board's filter is deliberately not applied: issues it hides are the ones Jira leaves
     * behind when it closes a sprint (JSWSERVER-20206). Sub-tasks are left out because they always
     * follow their parent.
     */
    List<Issue> incompleteIssues(ApplicationUser user, long sprintId, long boardId);

    /** Like {@link #incompleteIssues} but only the number, counting issues the user cannot see. */
    long countAllIncompleteIssues(ApplicationUser user, long sprintId, long boardId);

    /** Which of the issues match the board's filter. */
    Set<Long> issuesOnBoard(ApplicationUser user, long boardId, Collection<Long> issueIds);

    /** The issues' estimates, read from the field that the board is configured to use. */
    Estimates estimates(ApplicationUser user, long boardId, Collection<Issue> issues);

    /** The issue's summary, if it exists and the user can see it. */
    Optional<String> summary(ApplicationUser user, String issueKey);

    /** Whether the user may edit the issue and change its sprint. */
    boolean canMoveIssue(ApplicationUser user, Issue issue);

    /** Whether the issue is in the sprint now, read from the database rather than the index. */
    boolean isInSprint(ApplicationUser user, long issueId, long sprintId);

    /** Moves one issue to the sprint. Returns an error message, or empty when Jira accepted it. */
    Optional<String> moveIssue(ApplicationUser user, long issueId, long sprintId);

    /** Takes one issue out of its active or future sprint. Returns an error message, or empty like {@link #moveIssue}. */
    Optional<String> moveIssueToBacklog(ApplicationUser user, long issueId);
}
