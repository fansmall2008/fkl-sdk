package com.fkl.sdk.model;

/** Response of {@code POST /heartbeat}. */
public record HeartbeatResponse(String protocol, Long serverTime) {
}
