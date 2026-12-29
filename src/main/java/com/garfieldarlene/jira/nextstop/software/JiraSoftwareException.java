package com.garfieldarlene.jira.nextstop.software;

/** Jira Software is unavailable or refused a request that was expected to work. */
public class JiraSoftwareException extends RuntimeException {
    public JiraSoftwareException(String message) {
        super(message);
    }
}
