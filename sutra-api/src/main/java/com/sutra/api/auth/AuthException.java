package com.sutra.api.auth;

import org.springframework.http.HttpStatus;

/**
 * Domain exception raised on authentication, registration conflicts, lockout, or token failures.
 */
public class AuthException extends RuntimeException {

    private final HttpStatus status;
    private final String problemType;
    private final String title;

    public AuthException(HttpStatus status, String problemType, String title, String message) {
        super(message);
        this.status = status;
        this.problemType = problemType;
        this.title = title;
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getProblemType() {
        return problemType;
    }

    public String getTitle() {
        return title;
    }
}
