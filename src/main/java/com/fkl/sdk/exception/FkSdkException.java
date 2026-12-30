package com.fkl.sdk.exception;

/**
 * Base exception for all errors raised by the Frontend-Killer Agent SDK.
 */
public class FkSdkException extends RuntimeException {

    public FkSdkException(String message) {
        super(message);
    }

    public FkSdkException(String message, Throwable cause) {
        super(message, cause);
    }
}
