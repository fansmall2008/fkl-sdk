package com.fkl.sdk.model;

/**
 * Result of a conditional binary request (platform icon or game media).
 * {@code status} is {@code 200} (new body) or {@code 304} (not modified, {@code body} is {@code null}).
 */
public record BinaryResponse(int status, byte[] body, String contentType, String etag) {

    /** Whether the server answered {@code 304 Not Modified}. */
    public boolean notModified() {
        return status == 304;
    }
}
