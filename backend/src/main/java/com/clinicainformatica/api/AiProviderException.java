package com.clinicainformatica.api;

final class AiProviderException extends RuntimeException {
    private final int statusCode;
    private final boolean retryable;
    private final String detail;

    AiProviderException(String provider, int statusCode, boolean retryable) {
        this(provider, statusCode, retryable, "");
    }

    AiProviderException(String provider, int statusCode, boolean retryable, String detail) {
        super(provider + " request failed with status " + statusCode);
        this.statusCode = statusCode;
        this.retryable = retryable;
        this.detail = detail == null ? "" : detail;
    }

    AiProviderException(String provider, Throwable cause, boolean retryable) {
        super(provider + " request failed", cause);
        this.statusCode = 0;
        this.retryable = retryable;
        this.detail = "";
    }

    int statusCode() {
        return statusCode;
    }

    boolean retryable() {
        return retryable;
    }

    String detail() {
        return detail;
    }
}
