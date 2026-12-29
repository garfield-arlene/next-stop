package com.garfieldarlene.jira.nextstop.web;

import com.atlassian.jira.component.ComponentAccessor;
import com.atlassian.webresource.api.assembler.PageBuilderService;

import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/** Serves the empty Next Stop page inside Jira's normal layout. The script fills it in. */
public class NextStopServlet extends HttpServlet {

    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws IOException {
        if (ComponentAccessor.getJiraAuthenticationContext().getLoggedInUser() == null) {
            String query = request.getQueryString();
            String target = request.getServletPath() + request.getPathInfo() + (query == null ? "" : "?" + query);
            response.sendRedirect(request.getContextPath() + "/login.jsp?os_destination="
                + URLEncoder.encode(target, StandardCharsets.UTF_8));
            return;
        }
        ComponentAccessor.getOSGiComponentInstanceOfType(PageBuilderService.class).assembler().resources()
            .requireWebResource("com.garfieldarlene.jira.next-stop:next-stop-page");
        response.setContentType("text/html;charset=UTF-8");
        response.getWriter().write("""
            <html>
            <head><title>Next Stop</title><meta name="decorator" content="atl.general"></head>
            <body>
            <div class="aui-page-panel"><div class="aui-page-panel-inner">
            <main id="next-stop" class="aui-page-panel-content"></main>
            </div></div>
            </body>
            </html>
            """);
    }
}
