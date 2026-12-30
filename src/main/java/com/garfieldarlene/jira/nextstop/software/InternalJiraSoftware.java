package com.garfieldarlene.jira.nextstop.software;

import com.atlassian.greenhopper.model.query.ClauseToAdd;
import com.atlassian.greenhopper.model.rapid.RapidView;
import com.atlassian.greenhopper.model.rapid.StatisticsField;
import com.atlassian.greenhopper.model.validation.ErrorCollection;
import com.atlassian.greenhopper.service.ServiceOutcome;
import com.atlassian.greenhopper.service.ServiceResult;
import com.atlassian.greenhopper.service.issue.SearchService;
import com.atlassian.greenhopper.service.rapid.RapidViewClauseService;
import com.atlassian.greenhopper.service.rapid.RapidViewQueryService;
import com.atlassian.greenhopper.service.rapid.view.RapidViewPermissionService;
import com.atlassian.greenhopper.service.rapid.view.RapidViewService;
import com.atlassian.greenhopper.service.rapid.view.RapidViewSprintQueryService;
import com.atlassian.greenhopper.service.rapid.view.statistics.EstimateStatisticService;
import com.atlassian.greenhopper.service.sprint.Sprint;
import com.atlassian.greenhopper.service.sprint.SprintIssueService;
import com.atlassian.greenhopper.service.sprint.SprintPermissionService;
import com.atlassian.greenhopper.service.sprint.SprintQueryService;
import com.atlassian.greenhopper.service.sprint.SprintService;
import com.atlassian.jira.component.ComponentAccessor;
import com.atlassian.jira.issue.Issue;
import com.atlassian.jira.issue.MutableIssue;
import com.atlassian.jira.issue.fields.CustomField;
import com.atlassian.jira.jql.builder.JqlClauseBuilder;
import com.atlassian.jira.jql.builder.JqlQueryBuilder;
import com.atlassian.jira.permission.ProjectPermissions;
import com.atlassian.jira.user.ApplicationUser;
import com.atlassian.jira.util.I18nHelper;
import com.atlassian.query.Query;
import org.osgi.framework.Bundle;
import org.osgi.framework.BundleContext;
import org.osgi.framework.FrameworkUtil;
import org.osgi.framework.InvalidSyntaxException;
import org.osgi.framework.ServiceReference;
import org.springframework.context.ApplicationContext;

import java.util.Collection;
import java.util.Comparator;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import java.util.stream.StreamSupport;

/**
 * {@link JiraSoftware} on top of the internal services of Jira Software 10.3.
 *
 * <p>Jira Software exports these classes but does not publish the services. They are taken from its
 * Spring context, which is registered in the OSGi service registry. They are looked up on every use
 * so that Next Stop keeps working when Jira Software is disabled and enabled again.
 */
public class InternalJiraSoftware implements JiraSoftware {

    private static final String CONTEXT_NAME = "org.springframework.context.service.name";

    @Override
    public List<BoardRef> administeredBoards(ApplicationUser user) {
        RapidViewPermissionService permissions = service(RapidViewPermissionService.class);
        return value(user, service(RapidViewService.class).getRapidViews(user)).stream()
            .filter(RapidView::isSprintSupportEnabled)
            .filter(view -> permissions.canEdit(user, view))
            .map(InternalJiraSoftware::toRef)
            .sorted(Comparator.comparing(BoardRef::name, String.CASE_INSENSITIVE_ORDER))
            .toList();
    }

    @Override
    public Optional<BoardRef> board(ApplicationUser user, long boardId) {
        return findView(user, boardId).map(InternalJiraSoftware::toRef);
    }

    @Override
    public boolean canAdministerBoard(ApplicationUser user, long boardId) {
        return findView(user, boardId)
            .map(view -> service(RapidViewPermissionService.class).canEdit(user, view))
            .orElse(false);
    }

    @Override
    public List<SprintRef> openSprints(ApplicationUser user, long boardId) {
        return value(user, service(RapidViewSprintQueryService.class).getSprints(
                user, view(user, boardId), EnumSet.of(Sprint.State.ACTIVE, Sprint.State.FUTURE), false))
            .stream().map(InternalJiraSoftware::toRef).toList();
    }

    @Override
    public boolean canManageSprint(ApplicationUser user, long sprintId) {
        // Changing dates needs Manage Sprints. canUpdateSprint would also accept users who may only rename it.
        return service(SprintPermissionService.class).canUpdateDates(user, sprint(user, sprintId)).isValid();
    }

    @Override
    public List<Issue> incompleteIssues(ApplicationUser user, long sprintId, long boardId) {
        return value(user, service(SearchService.class).search(user, incompleteQuery(user, sprintId, boardId)))
            .getResults();
    }

    @Override
    public long countAllIncompleteIssues(ApplicationUser user, long sprintId, long boardId) {
        return value(user, service(SearchService.class)
            .searchCountOverrideSecurity(user, incompleteQuery(user, sprintId, boardId)));
    }

    @Override
    public Set<Long> issuesOnBoard(ApplicationUser user, long boardId, Collection<Long> issueIds) {
        if (issueIds.isEmpty()) {
            return Set.of();
        }
        Query boardQuery = value(user,
            service(RapidViewQueryService.class).getRapidViewQuery(user, view(user, boardId)));
        Query query = JqlQueryBuilder.newBuilder(boardQuery).where().defaultAnd()
            .issue().in(issueIds.toArray(Long[]::new)).buildQuery();
        return value(user, service(SearchService.class).search(user, query)).getResults().stream()
            .map(Issue::getId).collect(Collectors.toSet());
    }

    @Override
    public Estimates estimates(ApplicationUser user, long boardId, Collection<Issue> issues) {
        EstimateStatisticService service = service(EstimateStatisticService.class);
        StatisticsField statistic = service.getEstimateStatistic(view(user, boardId));
        if (statistic == null || !statistic.isFieldBased() || !service.isEstimateStatisticValidAndEnabled(statistic)) {
            return Estimates.NONE;
        }
        CustomField field = statistic.getField() instanceof CustomField custom ? custom : null;
        Map<Long, Double> values = new HashMap<>();
        for (Issue issue : issues) {
            if (service.isEstimateStatisticFieldAndNotApplicable(statistic, issue)) {
                continue;
            }
            if (field != null && issue.getCustomFieldValue(field) instanceof Number number) {
                values.put(issue.getId(), number.doubleValue());
            } else if (field == null && issue.getOriginalEstimate() != null) {
                values.put(issue.getId(), issue.getOriginalEstimate() / 3600.0);
            }
        }
        // The only field besides custom fields that a board can estimate with is the original time estimate.
        return new Estimates(field == null ? "Original estimate (hours)" : field.getName(), values);
    }

    @Override
    public Optional<String> summary(ApplicationUser user, String issueKey) {
        return Optional.ofNullable(ComponentAccessor.getIssueManager().getIssueObject(issueKey))
            .filter(issue -> ComponentAccessor.getPermissionManager()
                .hasPermission(ProjectPermissions.BROWSE_PROJECTS, issue, user))
            .map(Issue::getSummary);
    }

    @Override
    public boolean canMoveIssue(ApplicationUser user, Issue issue) {
        return ComponentAccessor.getIssueManager().isEditable(issue, user)
            && service(SprintPermissionService.class).canAddRemoveIssuesToSprint(user, List.of(issue)).isValid();
    }

    @Override
    public boolean isInSprint(ApplicationUser user, long issueId, long sprintId) {
        MutableIssue issue = ComponentAccessor.getIssueManager().getIssueObject(issueId);
        if (issue == null) {
            return false;
        }
        Iterable<Sprint> sprints = value(user, service(SprintIssueService.class).getSprintsForIssue(user, issue));
        return StreamSupport.stream(sprints.spliterator(), false).anyMatch(s -> s.getId() == sprintId);
    }

    @Override
    public Optional<String> moveIssue(ApplicationUser user, long issueId, long sprintId) {
        return change(user, issueId, issues -> service(SprintIssueService.class)
            .moveIssuesToSprint(user, sprint(user, sprintId), issues));
    }

    @Override
    public Optional<String> moveIssueToBacklog(ApplicationUser user, long issueId) {
        return change(user, issueId, issues -> service(SprintIssueService.class).moveIssuesToBacklog(user, issues));
    }

    private static Optional<String> change(ApplicationUser user, long issueId,
                                           Function<Collection<Issue>, ServiceResult> action) {
        MutableIssue issue = ComponentAccessor.getIssueManager().getIssueObject(issueId);
        if (issue == null) {
            return Optional.of("The issue no longer exists.");
        }
        ServiceResult result = action.apply(List.of(issue));
        return result.isValid() ? Optional.empty() : Optional.of(message(user, result));
    }

    private Query incompleteQuery(ApplicationUser user, long sprintId, long boardId) {
        ClauseToAdd notDone = value(user,
            service(RapidViewClauseService.class).getDefinitionOfNotDoneClause(user, view(user, boardId)));
        JqlClauseBuilder where = JqlQueryBuilder.newClauseBuilder().defaultAnd()
            .addClause(service(SprintQueryService.class).getSprintClause(sprint(user, sprintId)))
            .issueTypeIsStandard();
        if (notDone.hasClause()) {
            where.addClause(notDone.getClause());
        }
        return where.buildQuery();
    }

    private Optional<RapidView> findView(ApplicationUser user, long boardId) {
        ServiceOutcome<RapidView> outcome = service(RapidViewService.class).getRapidView(user, boardId);
        return outcome.isValid()
            ? Optional.of(outcome.getValue()).filter(RapidView::isSprintSupportEnabled)
            : Optional.empty();
    }

    private RapidView view(ApplicationUser user, long boardId) {
        return findView(user, boardId)
            .orElseThrow(() -> new JiraSoftwareException("Board " + boardId + " is not available."));
    }

    private Sprint sprint(ApplicationUser user, long sprintId) {
        return value(user, service(SprintService.class).getSprint(user, sprintId));
    }

    private static BoardRef toRef(RapidView view) {
        return new BoardRef(view.getId(), view.getName());
    }

    private static SprintRef toRef(Sprint sprint) {
        return new SprintRef(sprint.getId(), sprint.getName(), SprintRef.State.valueOf(sprint.getState().name()),
            sprint.getEndDate() == null ? null : sprint.getEndDate().toString(), sprint.isAutoStartStop());
    }

    private static <T> T value(ApplicationUser user, ServiceOutcome<T> outcome) {
        if (outcome.isInvalid()) {
            throw new JiraSoftwareException(message(user, outcome));
        }
        return outcome.getValue();
    }

    private static String message(ApplicationUser user, ServiceResult result) {
        I18nHelper i18n = ComponentAccessor.getI18nHelperFactory().getInstance(user);
        String text = result.getErrors().getErrors().stream()
            .map((ErrorCollection.ErrorItem e) -> i18n.getText(e.getMessageKey(), e.getParams()))
            .collect(Collectors.joining(" "));
        return text.isBlank() ? "Jira Software gave no reason." : text;
    }

    private static <T> T service(Class<T> type) {
        Bundle bundle = FrameworkUtil.getBundle(SprintService.class);
        BundleContext bundleContext = bundle == null ? null : bundle.getBundleContext();
        if (bundleContext == null) {
            throw new JiraSoftwareException("Jira Software is not running.");
        }
        try {
            ServiceReference<?>[] references = bundleContext.getServiceReferences(
                ApplicationContext.class.getName(), "(" + CONTEXT_NAME + "=" + bundle.getSymbolicName() + ")");
            if (references == null) {
                throw new JiraSoftwareException("Jira Software has not finished starting.");
            }
            try {
                return ((ApplicationContext) bundleContext.getService(references[0])).getBean(type);
            } finally {
                bundleContext.ungetService(references[0]);
            }
        } catch (InvalidSyntaxException e) {
            throw new IllegalStateException(e);
        }
    }
}
