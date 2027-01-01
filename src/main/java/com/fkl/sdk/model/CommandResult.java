package com.fkl.sdk.model;

import java.util.Set;

/**
 * Request body of {@code POST /control/{commandId}/result}: the execution status reported by the agent.
 *
 * @param status  one of {@link #ACCEPTED}, {@link #RUNNING}, {@link #COMPLETED}, {@link #FAILED}, {@link #REJECTED}
 * @param message optional human-readable detail
 */
public record CommandResult(String status, String message) {

    public static final String ACCEPTED = "ACCEPTED";
    public static final String RUNNING = "RUNNING";
    public static final String COMPLETED = "COMPLETED";
    public static final String FAILED = "FAILED";
    public static final String REJECTED = "REJECTED";

    private static final Set<String> VALID = Set.of(ACCEPTED, RUNNING, COMPLETED, FAILED, REJECTED);

    public CommandResult {
        if (status == null || !VALID.contains(status)) {
            throw new IllegalArgumentException("status must be one of " + VALID);
        }
    }

    public static CommandResult accepted(String message) {
        return new CommandResult(ACCEPTED, message);
    }

    public static CommandResult running(String message) {
        return new CommandResult(RUNNING, message);
    }

    public static CommandResult completed(String message) {
        return new CommandResult(COMPLETED, message);
    }

    public static CommandResult failed(String message) {
        return new CommandResult(FAILED, message);
    }

    public static CommandResult rejected(String message) {
        return new CommandResult(REJECTED, message);
    }
}
