package com.fkl.sdk.model;

/**
 * Control command pushed by FK over {@code GET /control/stream} ({@code event: command}).
 * Clients must ignore unknown fields and unknown command types.
 *
 * @param id         command id ({@code cmd_} prefix), used when reporting the result
 * @param type       command type; {@link #TYPE_LAUNCH} is the only type defined by Agent API v1
 * @param gameId     FK game id
 * @param gameName   display name hint (authoritative data is {@code GET /games/{gameId}})
 * @param platformId FK platform id hint
 * @param systemKey  FK system key hint
 * @param version    run format; {@code null} / {@code ""} / {@code default} mean the default format
 * @param issuedAt   issue time in milliseconds
 * @param expiresAt  expiry time in milliseconds; expired commands must be rejected
 */
public record ControlCommand(
        String id,
        String type,
        Long gameId,
        String gameName,
        Long platformId,
        String systemKey,
        String version,
        Long issuedAt,
        Long expiresAt) {

    /** The only command type defined by Agent API v1: run a game on the device. */
    public static final String TYPE_LAUNCH = "launch";

    /** Whether this command is a {@code launch} command. */
    public boolean isLaunch() {
        return TYPE_LAUNCH.equals(type);
    }

    /** Whether the command has expired at the given epoch-millisecond timestamp. */
    public boolean isExpiredAt(long nowMillis) {
        return expiresAt != null && nowMillis > expiresAt;
    }
}
