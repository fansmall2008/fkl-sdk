package com.fkl.sdk.exception;

/**
 * Network, timeout or response-parsing failure; no valid API response was received.
 */
public final class FkTransportException extends FkSdkException {

    public FkTransportException(String message) {
        super(message);
    }

    public FkTransportException(String message, Throwable cause) {
        super(message, cause);
    }
}
