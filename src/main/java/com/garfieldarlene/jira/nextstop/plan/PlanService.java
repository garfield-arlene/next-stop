package com.garfieldarlene.jira.nextstop.plan;

import com.atlassian.jira.user.ApplicationUser;
import com.garfieldarlene.jira.nextstop.software.BoardRef;
import com.garfieldarlene.jira.nextstop.software.JiraUsers;
import com.garfieldarlene.jira.nextstop.transfer.Destination;
import com.garfieldarlene.jira.nextstop.transfer.Move;
import com.garfieldarlene.jira.nextstop.transfer.Target;
import com.garfieldarlene.jira.nextstop.transfer.TransferException;
import com.garfieldarlene.jira.nextstop.transfer.TransferException.Reason;
import com.garfieldarlene.jira.nextstop.transfer.TransferReport;
import com.garfieldarlene.jira.nextstop.transfer.TransferRequest;
import com.garfieldarlene.jira.nextstop.transfer.TransferService;

import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Saved plans. Shared by everyone who may move issues out of the sprint. */
public class PlanService {

    static final String CHANGED = "Someone else changed or deleted the saved plan in the meantime.";

    private final TransferService transfers;
    private final PlanStore store;
    private final JiraUsers users;

    public PlanService(TransferService transfers, PlanStore store, JiraUsers users) {
        this.transfers = transfers;
        this.store = store;
        this.users = users;
    }

    /** The sprint's saved plan, if there is one. */
    public Optional<SavedPlan> find(ApplicationUser user, long boardId, long sprintId) {
        transfers.requireSource(user, boardId, sprintId);
        return store.find(sprintId).map(this::view);
    }

    /** Saves a plan that the user would be allowed to run. */
    public SavedPlan save(ApplicationUser user, long boardId, long sprintId, PlanContent content) {
        if (content == null) {
            throw new TransferException(Reason.INVALID, "There is no plan to save.");
        }
        List<Move> moves = content.moves() == null ? List.of() : content.moves();
        Destination rest = content.rest() == null ? Destination.STAY : content.rest();
        Instant runAt = time(content.runAt());
        TransferReport preview = transfers.preview(user, new TransferRequest(boardId, sprintId, moves, rest));
        List<Target> targets = preview.targets();
        if (targets.isEmpty()) {
            throw new TransferException(Reason.INVALID, "Choose where to send at least one issue.");
        }
        targets.stream().map(Target::problem).filter(problem -> problem != null).findFirst().ifPresent(problem -> {
            throw new TransferException(Reason.INVALID, "The plan cannot be saved. " + problem);
        });
        StoredPlan plan = new StoredPlan(0, boardId, sprintId, preview.source().name(), user.getKey(), Instant.now(),
            runAt, moves, rest);
        if (!store.save(plan, content.revision())) {
            throw new TransferException(Reason.CONFLICT, CHANGED);
        }
        return store.find(sprintId).map(this::view).orElseThrow(() -> new TransferException(Reason.CONFLICT, CHANGED));
    }

    /** Deletes the plan, unless it has changed since the user saw it. */
    public void delete(ApplicationUser user, long boardId, long sprintId, long revision) {
        transfers.requireSource(user, boardId, sprintId);
        if (!store.delete(sprintId, revision)) {
            throw new TransferException(Reason.CONFLICT, CHANGED);
        }
    }

    /** The scheduled plans of all boards the user administers, the earliest first. */
    public List<SavedPlan> scheduled(ApplicationUser user) {
        List<StoredPlan> scheduled = store.scheduled();
        if (scheduled.isEmpty()) {
            return List.of();
        }
        Set<Long> boards = transfers.boards(user).stream().map(BoardRef::id).collect(Collectors.toSet());
        return scheduled.stream().filter(plan -> boards.contains(plan.boardId())).map(this::view).toList();
    }

    private static Instant time(String runAt) {
        if (runAt == null) {
            return null;
        }
        Instant time;
        try {
            time = OffsetDateTime.parse(runAt).toInstant();
        } catch (DateTimeParseException e) {
            throw new TransferException(Reason.INVALID, "\"" + runAt + "\" is not a date and time with a time zone.");
        }
        if (time.isBefore(Instant.now())) {
            throw new TransferException(Reason.INVALID, "The time to run the plan has passed. Choose a later one.");
        }
        return time;
    }

    private SavedPlan view(StoredPlan plan) {
        return new SavedPlan(plan.revision(), plan.boardId(), plan.sprintId(), plan.sprintName(), users.name(plan.userKey()),
            plan.savedAt().toString(), plan.runAt() == null ? null : plan.runAt().toString(), plan.moves(), plan.rest());
    }
}
