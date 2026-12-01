package com.recruiter;

import org.springframework.http.HttpStatus;

public class ApiException extends RuntimeException {
    final HttpStatus status;

    ApiException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    static ApiException bad(String m) { return new ApiException(HttpStatus.BAD_REQUEST, m); }
    static ApiException notFound(String m) { return new ApiException(HttpStatus.NOT_FOUND, m); }
    static ApiException conflict(String m) { return new ApiException(HttpStatus.CONFLICT, m); }
    static ApiException unauthorized(String m) { return new ApiException(HttpStatus.UNAUTHORIZED, m); }
}
