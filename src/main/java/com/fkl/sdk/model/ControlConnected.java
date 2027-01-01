package com.fkl.sdk.model;

/**
 * Payload of the SSE {@code connected} event on {@code GET /control/stream}.
 *
 * @param protocol   protocol version ({@code "v1"})
 * @param serverTime server clock in milliseconds
 */
public record ControlConnected(String protocol, Long serverTime) {
}
