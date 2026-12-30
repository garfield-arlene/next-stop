package com.garfieldarlene.jira.nextstop.software;

import com.atlassian.jira.user.ApplicationUser;

import java.util.Optional;
import java.util.function.Supplier;

/** What Next Stop needs to know about the users it stores by key. */
public interface JiraUsers {

    /** The user, unless deleted, disabled or without access to Jira Software. */
    Optional<ApplicationUser> active(String key);

    /** The display name, or the key if the user does not exist anymore. */
    String name(String key);

    /** Does something in the background as if the user were logged in, so that Jira records it under their name. */
    <T> T as(ApplicationUser user, Supplier<T> action);
}
