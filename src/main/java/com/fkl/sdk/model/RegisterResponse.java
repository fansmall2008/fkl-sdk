package com.fkl.sdk.model;

/**
 * Response of {@code POST /register}. The {@code token} is only ever returned this once.
 */
public record RegisterResponse(String protocol, ServerInfo server, DeviceInfo device, String token) {
}
