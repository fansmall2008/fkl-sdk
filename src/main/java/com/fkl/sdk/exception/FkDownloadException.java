package com.fkl.sdk.exception;

/**
 * A resumable download could not be completed or failed its size/consistency verification.
 */
public final class FkDownloadException extends FkSdkException {

    public FkDownloadException(String message) {
        super(message);
    }

    public FkDownloadException(String message, Throwable cause) {
        super(message, cause);
    }
}
