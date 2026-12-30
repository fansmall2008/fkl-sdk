package com.fkl.sdk.model;

/**
 * Request body for {@code POST /register}. {@code pairCode} is required; the other fields are optional.
 */
public record RegisterRequest(String pairCode, String name, String os, String arch, String hostname, String agentVersion) {
}
