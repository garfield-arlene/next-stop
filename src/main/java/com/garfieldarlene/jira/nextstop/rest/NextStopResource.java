package com.garfieldarlene.jira.nextstop.rest;

import com.atlassian.jira.component.ComponentAccessor;
import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.plan.PlanContent;
import com.garfieldarlene.jira.nextstop.plan.PlanService;
import com.garfieldarlene.jira.nextstop.run.RunService;
import com.garfieldarlene.jira.nextstop.software.JiraSoftwareException;
import com.garfieldarlene.jira.nextstop.transfer.TransferException;
import com.garfieldarlene.jira.nextstop.transfer.TransferRequest;
import com.garfieldarlene.jira.nextstop.transfer.TransferService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.inject.Inject;
import javax.servlet.http.HttpServletRequest;
import javax.ws.rs.Consumes;
import javax.ws.rs.DELETE;
import javax.ws.rs.GET;
import javax.ws.rs.HttpMethod;
import javax.ws.rs.POST;
import javax.ws.rs.PUT;
import javax.ws.rs.Path;
import javax.ws.rs.PathParam;
import javax.ws.rs.Produces;
import javax.ws.rs.QueryParam;
import javax.ws.rs.core.Context;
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
    private final PlanService plans;
    private final RunService runs;

    @Context
    private HttpServletRequest http;

    @Inject
    public NextStopResource(TransferService transfers, PlanService plans, RunService runs) {
        this.transfers = transfers;
        this.plans = plans;
        this.runs = runs;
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

    /** Runs a transfer now. Deletes the saved plan it came from, if its revision is given. */
    @POST
    @Path("transfers/run")
    public Response run(@QueryParam("planRevision") Long planRevision, TransferRequest request) {
        return respond(user -> runs.runNow(user, request, planRevision));
    }

    /** The scheduled plans of all boards the user administers. */
    @GET
    @Path("plans/scheduled")
    public Response scheduledPlans() {
        return respond(plans::scheduled);
    }

    /** The latest runs of a board. */
    @GET
    @Path("boards/{boardId}/runs")
    public Response runs(@PathParam("boardId") long boardId) {
        return respond(user -> runs.latest(user, boardId));
    }

    /** A run with its issues. */
    @GET
    @Path("boards/{boardId}/runs/{runId}")
    public Response run(@PathParam("boardId") long boardId, @PathParam("runId") long runId) {
        return respond(user -> runs.find(user, boardId, runId));
    }

    /** The saved plan of a sprint. Without one, the answer is empty. */
    @GET
    @Path("boards/{boardId}/sprints/{sprintId}/plan")
    public Response plan(@PathParam("boardId") long boardId, @PathParam("sprintId") long sprintId) {
        return respond(user -> plans.find(user, boardId, sprintId).orElse(null));
    }

    /** Saves the plan of a sprint. */
    @PUT
    @Path("boards/{boardId}/sprints/{sprintId}/plan")
    public Response savePlan(@PathParam("boardId") long boardId, @PathParam("sprintId") long sprintId, PlanContent content) {
        return respond(user -> plans.save(user, boardId, sprintId, content));
    }

    /** Deletes the saved plan of a sprint. */
    @DELETE
    @Path("boards/{boardId}/sprints/{sprintId}/plan")
    public Response deletePlan(@PathParam("boardId") long boardId, @PathParam("sprintId") long sprintId,
                               @QueryParam("revision") long revision) {
        return respond(user -> {
            plans.delete(user, boardId, sprintId, revision);
            return null;
        });
    }

    private Response respond(Function<ApplicationUser, Object> action) {
        // Jira's REST framework hands an OPTIONS request to the method it asks about. It must not change anything.
        if (HttpMethod.OPTIONS.equals(http.getMethod())) {
            return Response.status(Response.Status.METHOD_NOT_ALLOWED).build();
        }
        ApplicationUser user = ComponentAccessor.getJiraAuthenticationContext().getLoggedInUser();
        if (user == null) {
            return error(Response.Status.UNAUTHORIZED, "Log in to use Next Stop.");
        }
        try {
            Object result = action.apply(user);
            return result == null ? Response.noContent().build() : Response.ok(result).build();
        } catch (TransferException e) {
            return error(switch (e.getReason()) {
                case INVALID -> Response.Status.BAD_REQUEST;
                case FORBIDDEN -> Response.Status.FORBIDDEN;
                case NOT_FOUND -> Response.Status.NOT_FOUND;
                case CONFLICT -> Response.Status.CONFLICT;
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
