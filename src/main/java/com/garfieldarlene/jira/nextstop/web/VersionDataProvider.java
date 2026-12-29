package com.garfieldarlene.jira.nextstop.web;

import com.atlassian.jira.component.ComponentAccessor;
import com.atlassian.json.marshal.Jsonable;
import com.atlassian.json.marshal.wrapped.JsonableString;
import com.atlassian.webresource.api.data.WebResourceDataProvider;

/** Gives the scripts the installed version of Next Stop, as Jira's app list shows it. */
public class VersionDataProvider implements WebResourceDataProvider {

    @Override
    public Jsonable get() {
        return new JsonableString(ComponentAccessor.getPluginAccessor().getPlugin("com.garfieldarlene.jira.next-stop")
            .getPluginInformation().getVersion());
    }
}
