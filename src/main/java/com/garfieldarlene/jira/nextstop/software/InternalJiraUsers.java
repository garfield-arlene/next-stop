package com.garfieldarlene.jira.nextstop.software;

import com.atlassian.application.api.ApplicationKey;
import com.atlassian.jira.application.ApplicationAuthorizationService;
import com.atlassian.jira.component.ComponentAccessor;
import com.atlassian.jira.security.JiraAuthenticationContext;
import com.atlassian.jira.user.ApplicationUser;

import java.util.Optional;
import java.util.function.Supplier;

/** {@link JiraUsers} on top of Jira's API. */
public class InternalJiraUsers implements JiraUsers {

    private static final ApplicationKey JIRA_SOFTWARE = ApplicationKey.valueOf("jira-software");

    @Override
    public Optional<ApplicationUser> active(String key) {
        // Boards and projects may still accept someone who lost access to Jira, because such users normally cannot log in.
        return Optional.ofNullable(ComponentAccessor.getUserManager().getUserByKey(key)).filter(ApplicationUser::isActive)
            .filter(user -> ComponentAccessor.getComponent(ApplicationAuthorizationService.class)
                .canUseApplication(user, JIRA_SOFTWARE));
    }

    @Override
    public String name(String key) {
        ApplicationUser user = ComponentAccessor.getUserManager().getUserByKey(key);
        return user == null ? key : user.getDisplayName();
    }

    @Override
    public <T> T as(ApplicationUser user, Supplier<T> action) {
        JiraAuthenticationContext context = ComponentAccessor.getJiraAuthenticationContext();
        ApplicationUser before = context.getLoggedInUser();
        context.setLoggedInUser(user);
        try {
            return action.get();
        } finally {
            context.setLoggedInUser(before);
        }
    }
}
