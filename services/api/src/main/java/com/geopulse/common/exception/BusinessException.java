package com.geopulse.common.exception;

import java.net.URI;
import org.springframework.http.HttpStatus;

public class BusinessException extends RuntimeException {

    private final HttpStatus status;
    private final String errorCode;
    private final URI type;

    public BusinessException(HttpStatus status, String errorCode, String message) {
        super(message);
        this.status = status;
        this.errorCode = errorCode;
        this.type = URI.create("https://geopulse.dev/errors/" + errorCode.toLowerCase().replace('_', '-'));
    }

    public HttpStatus getStatus() {
        return status;
    }

    public String getErrorCode() {
        return errorCode;
    }

    public URI getType() {
        return type;
    }
}
