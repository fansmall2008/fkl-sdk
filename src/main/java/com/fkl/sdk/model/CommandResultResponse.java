package com.fkl.sdk.model;

/** Response of {@code POST /control/{commandId}/result}: the status recorded by FK. */
public record CommandResultResponse(String commandId, String status) {
}
