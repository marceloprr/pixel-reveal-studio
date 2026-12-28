package com.pixelreveal.elevenlabs;

/**
 * Typed error raised by {@link ElevenLabsClient} on configuration, HTTP, rate-limit or transport failures.
 * Never includes the API key in its message.
 */
public class ElevenLabsException extends RuntimeException {
    private final int statusCode;
    private final boolean retryable;
    private final Long retryAfterSeconds;
    private final String requestId;

    public ElevenLabsException(String message, int statusCode, boolean retryable, Long retryAfterSeconds, String requestId) {
        super(message);
        this.statusCode = statusCode;
        this.retryable = retryable;
        this.retryAfterSeconds = retryAfterSeconds;
        this.requestId = requestId;
    }

    public ElevenLabsException(String message, Throwable cause, boolean retryable) {
        super(message, cause);
        this.statusCode = 0;
        this.retryable = retryable;
        this.retryAfterSeconds = null;
        this.requestId = null;
    }

    public int statusCode() {
        return statusCode;
    }

    public boolean retryable() {
        return retryable;
    }

    public Long retryAfterSeconds() {
        return retryAfterSeconds;
    }

    public String requestId() {
        return requestId;
    }
}
