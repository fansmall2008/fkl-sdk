package com.fkl.sdk.exception;

/**
 * An error response returned by the FK Agent API: {@code { "success": false, "code": "...", "message": "..." }}.
 */
public final class FkApiException extends FkSdkException {

    private final int httpStatus;
    private final String code;

    public FkApiException(int httpStatus, String code, String message) {
        super(message == null || message.isBlank()
                ? "HTTP " + httpStatus + " (" + code + ")"
                : message);
        this.httpStatus = httpStatus;
        this.code = code;
    }

    /** HTTP status code of the failed response. */
    public int httpStatus() {
        return httpStatus;
    }

    /** Contract error code, e.g. {@code UNAUTHORIZED}, {@code GAME_NOT_FOUND}, {@code RATE_LIMITED}. */
    public String code() {
        return code;
    }
}
