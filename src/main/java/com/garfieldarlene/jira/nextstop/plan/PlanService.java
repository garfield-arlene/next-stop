package com.garfieldarlene.jira.nextstop.plan;

import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Move;
import com.garfieldarlene.jira.nextstop.transfer.Target;
import com.garfieldarlene.jira.nextstop.transfer.TransferException;
import com.garfieldarlene.jira.nextstop.transfer.TransferException.Reason;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport;
import com.garfieldarlene.jira.nextstop.transfer.TransferRequest;
import com.garfieldarlene.jira.nextstop.transfer.TransferService;

import java.util.List;
import java.util.Optional;

/** Saved plans. Shared by everyone who may move issues out of the sprint. */
public class PlanService {

    static final String CHANGED = "Someone else changed or deleted the saved plan in the meantime.";

    private final TransferService transfers;
    private final PlanStore store;

    public PlanService(TransferService transfers, PlanStore store) {
        this.transfers = transfers;
        this.store = store;
    }

    /** The sprint's saved plan, if there is one. */
    public Optional<SavedPlan> find(ApplicationUser user, long boardId, long sprintId) {
        transfers.requireSource(user, boardId, sprintId);
        return store.find(sprintId);
    }

    /** Saves a plan that the user would be allowed to run. */
    public SavedPlan save(ApplicationUser user, long boardId, long sprintId, PlanContent content) {
        if (content == null) {
            throw new TransferException(Reason.INVALID, "There is no plan to save.");
        }
        List<Move> moves = content.moves() == null ? List.of() : content.moves();
        Destination rest = content.rest() == null ? Destination.STAY : content.rest();
        List<Target> targets = transfers.preview(user, new TransferRequest(boardId, sprintId, moves, rest)).targets();
        if (targets.isEmpty()) {
            throw new TransferException(Reason.INVALID, "Choose where to send at least one issue.");
        }
        targets.stream().map(Target::problem).filter(problem -> problem != null).findFirst().ifPresent(problem -> {
            throw new TransferException(Reason.INVALID, "The plan cannot be saved. " + problem);
        });
        if (!store.save(sprintId, new PlanContent(content.revision(), moves, rest), user.getKey())) {
            throw new TransferException(Reason.CONFLICT, CHANGED);
        }
        return store.find(sprintId).orElseThrow(() -> new TransferException(Reason.CONFLICT, CHANGED));
    }

    /** Deletes the plan, unless it has changed since the user saw it. */
    public void delete(ApplicationUser user, long boardId, long sprintId, long revision) {
        transfers.requireSource(user, boardId, sprintId);
        if (!store.delete(sprintId, revision)) {
            throw new TransferException(Reason.CONFLICT, CHANGED);
        }
    }

    /**
     * Runs a transfer. This uses up the saved plan it came from, unless nothing could be moved.
     *
     * @param revision the saved plan the user started from, or null
     */
    public TransferReport run(ApplicationUser user, TransferRequest request, Long revision) {
        TransferReport report = transfers.run(user, request);
        if (revision != null && report.status() != TransferReport.Status.FAILED) {
            store.delete(report.source().id(), revision);
        }
        return report;
    }
}
