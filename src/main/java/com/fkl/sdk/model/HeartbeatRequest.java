package com.fkl.sdk.model;

import java.util.List;

/**
 * Request body of {@code POST /heartbeat}. Every field is optional.
 * <ul>
 *   <li>{@code agentVersion}: reported when non-blank</li>
 *   <li>{@code playableSystems}: {@code null} means "not reported" (FK keeps the previous value);
 *       an empty list reports "no runnable system" and replaces the previous value</li>
 *   <li>{@code runningGameId}: tri-state — not reported, set to a game id, or explicitly cleared
 *       to {@code null} with {@link Builder#clearRunningGame()}</li>
 * </ul>
 */
public final class HeartbeatRequest {

    private final String agentVersion;
    private final List<String> playableSystems;
    private final boolean runningGameIdPresent;
    private final Long runningGameId;

    private HeartbeatRequest(Builder builder) {
        this.agentVersion = builder.agentVersion;
        this.playableSystems = builder.playableSystems;
        this.runningGameIdPresent = builder.runningGameIdPresent;
        this.runningGameId = builder.runningGameId;
    }

    public static Builder builder() {
        return new Builder();
    }

    public String agentVersion() {
        return agentVersion;
    }

    public List<String> playableSystems() {
        return playableSystems;
    }

    /** Whether {@code runningGameId} is part of the request (including an explicit {@code null}). */
    public boolean hasRunningGameId() {
        return runningGameIdPresent;
    }

    public Long runningGameId() {
        return runningGameId;
    }

    public static final class Builder {
        private String agentVersion;
        private List<String> playableSystems;
        private boolean runningGameIdPresent;
        private Long runningGameId;

        private Builder() {
        }

        public Builder agentVersion(String agentVersion) {
            this.agentVersion = agentVersion;
            return this;
        }

        /** Full replacement of the runnable system keys; an empty list clears them. */
        public Builder playableSystems(List<String> playableSystems) {
            this.playableSystems = playableSystems == null ? null : List.copyOf(playableSystems);
            return this;
        }

        /** Reports the game currently running on the device. */
        public Builder runningGameId(Long gameId) {
            this.runningGameIdPresent = true;
            this.runningGameId = gameId;
            return this;
        }

        /** Reports that no game is running ({@code "runningGameId": null}). */
        public Builder clearRunningGame() {
            this.runningGameIdPresent = true;
            this.runningGameId = null;
            return this;
        }

        public HeartbeatRequest build() {
            return new HeartbeatRequest(this);
        }
    }
}
