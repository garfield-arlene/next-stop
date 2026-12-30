package com.garfieldarlene.jira.nextstop.transfer;

/** The transfer cannot be previewed or run at all. The message is shown to the user. */
public class TransferException extends RuntimeException {

    /** Why the transfer was refused. */
    public enum Reason { INVALID, FORBIDDEN, NOT_FOUND, CONFLICT }

    private final Reason reason;

    public TransferException(Reason reason, String message) {
        super(message);
        this.reason = reason;
    }

    public Reason getReason() {
        return reason;
    }
}
