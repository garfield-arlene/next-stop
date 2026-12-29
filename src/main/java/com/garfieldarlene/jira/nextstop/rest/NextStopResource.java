package com.garfieldarlene.jira.nextstop.rest;

import com.atlassian.jira.component.ComponentAccessor;
import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.software.JiraSoftwareException;
import com.garfieldarlene.jira.nextstop.transfer.TransferException;
import com.garfieldarlene.jira.nextstop.transfer.TransferRequest;
import com.garfieldarlene.jira.nextstop.transfer.TransferService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.ws.rs.Consumes;
import javax.ws.rs.GET;
import javax.ws.rs.POST;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.core.MediaType;
import javax.ws.rs.core.Response;
import java.util.Map;
import java.util.function.Function;

/** The REST API behind the Next Stop page. Always acts as the logged-in user. */
@Path("/")
@Consumes(MediaType.APPLICATION_JSON)
@Produces(MediaType.APPLICATION_JSON)
public class NextStopResource {

    private static final Logger LOG = LoggerFactory.getLogger(NextStopResource.class);

    private final TransferService transfers;

    @Inject
    public NextStopResource(TransferService transfers) {
        this.transfers = transfers;
    }

    /** Boards the user can move issues from and to. */
    @GET
    @Path("boards")
    public Response boards() {
        return respond(transfers::boards);
    }

    /** Active and future sprints of a board. */
    @GET
    @Path("boards/{boardId}/sprints")
    public Response sprints(@PathParam("boardId") long boardId) {
        return respond(user -> transfers.sprints(user, boardId));
    }

    /** Shows what a transfer would do. Changes nothing. */
    @POST
    @Path("transfers/preview")
    public Response preview(TransferRequest request) {
        return respond(user -> transfers.preview(user, request));
    }

    /** Runs a transfer now. */
    @POST
    @Path("transfers/run")
    public Response run(TransferRequest request) {
        return respond(user -> transfers.run(user, request));
    }

    private static Response respond(Function<ApplicationUser, Object> action) {
        ApplicationUser user = ComponentAccessor.getJiraAuthenticationContext().getLoggedInUser();
        if (user == null) {
            return error(Response.Status.UNAUTHORIZED, "Log in to use Next Stop.");
        }
        try {
            return Response.ok(action.apply(user)).build();
        } catch (TransferException e) {
            return error(switch (e.getReason()) {
                case INVALID -> Response.Status.BAD_REQUEST;
                case FORBIDDEN -> Response.Status.FORBIDDEN;
                case NOT_FOUND -> Response.Status.NOT_FOUND;
            }, e.getMessage());
        } catch (JiraSoftwareException e) {
            LOG.warn("Jira Software could not complete a Next Stop request", e);
            return error(Response.Status.SERVICE_UNAVAILABLE, e.getMessage());
        }
    }

    private static Response error(Response.Status status, String message) {
        return Response.status(status).entity(Map.of("message", message)).build();
    }
}
