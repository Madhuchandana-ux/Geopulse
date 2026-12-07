package com.geopulse.common.exception;

import io.micrometer.tracing.Tracer;
import io.sentry.Sentry;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.validation.ConstraintViolationException;
import java.net.URI;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.orm.ObjectOptimisticLockingFailureException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingRequestHeaderException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final Tracer tracer;

    public GlobalExceptionHandler(Tracer tracer) {
        this.tracer = tracer;
    }

    @ExceptionHandler(BusinessException.class)
    public ProblemDetail handleBusinessException(BusinessException ex, HttpServletRequest request) {
        return buildProblem(
            ex.getStatus(),
            ex.getType(),
            ex.getStatus().getReasonPhrase(),
            ex.getMessage(),
            ex.getErrorCode(),
            request,
            List.of()
        );
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ProblemDetail handleValidation(MethodArgumentNotValidException ex, HttpServletRequest request) {
        List<Map<String, String>> violations = ex.getBindingResult().getFieldErrors().stream()
            .map(err -> Map.of(
                "field", err.getField(),
                "message", err.getDefaultMessage() == null ? "invalid value" : err.getDefaultMessage()
            ))
            .toList();

        return buildProblem(
            HttpStatus.BAD_REQUEST,
            URI.create("https://geopulse.dev/errors/validation-failed"),
            "Validation Failed",
            "One or more request fields failed validation.",
            "VALIDATION_FAILED",
            request,
            violations
        );
    }

    @ExceptionHandler(ConstraintViolationException.class)
    public ProblemDetail handleConstraintViolation(ConstraintViolationException ex, HttpServletRequest request) {
        List<Map<String, String>> violations = ex.getConstraintViolations().stream()
            .map(v -> Map.of(
                "field", v.getPropertyPath().toString(),
                "message", v.getMessage()
            ))
            .toList();

        return buildProblem(
            HttpStatus.BAD_REQUEST,
            URI.create("https://geopulse.dev/errors/validation-failed"),
            "Validation Failed",
            "Request constraint validation failed.",
            "VALIDATION_FAILED",
            request,
            violations
        );
    }

    @ExceptionHandler({
        HttpMessageNotReadableException.class,
        MissingRequestHeaderException.class,
        MissingServletRequestParameterException.class,
        MethodArgumentTypeMismatchException.class,
        IllegalArgumentException.class
    })
    public ProblemDetail handleBadRequest(Exception ex, HttpServletRequest request) {
        return buildProblem(
            HttpStatus.BAD_REQUEST,
            URI.create("https://geopulse.dev/errors/bad-request"),
            "Bad Request",
            ex.getMessage(),
            "BAD_REQUEST",
            request,
            List.of()
        );
    }

    @ExceptionHandler(ObjectOptimisticLockingFailureException.class)
    public ProblemDetail handleOptimisticLock(ObjectOptimisticLockingFailureException ex, HttpServletRequest request) {
        return buildProblem(
            HttpStatus.CONFLICT,
            URI.create("https://geopulse.dev/errors/concurrent-modification"),
            "Concurrent Modification",
            "Resource was modified concurrently. Please refresh and retry.",
            "CONCURRENT_MODIFICATION",
            request,
            List.of()
        );
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ProblemDetail handleDataIntegrity(DataIntegrityViolationException ex, HttpServletRequest request) {
        log.warn("Data integrity violation on path={}", request.getRequestURI(), ex);
        return buildProblem(
            HttpStatus.CONFLICT,
            URI.create("https://geopulse.dev/errors/data-conflict"),
            "Data Conflict",
            "Operation violated a uniqueness or referential integrity constraint.",
            "DATA_CONFLICT",
            request,
            List.of()
        );
    }

    @ExceptionHandler(AuthenticationException.class)
    public ProblemDetail handleAuth(AuthenticationException ex, HttpServletRequest request) {
        return buildProblem(
            HttpStatus.UNAUTHORIZED,
            URI.create("https://geopulse.dev/errors/unauthorized"),
            "Unauthorized",
            "Authentication is required or credentials are invalid.",
            "UNAUTHORIZED",
            request,
            List.of()
        );
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ProblemDetail handleAccessDenied(AccessDeniedException ex, HttpServletRequest request) {
        return buildProblem(
            HttpStatus.FORBIDDEN,
            URI.create("https://geopulse.dev/errors/forbidden"),
            "Forbidden",
            "You do not have permission to perform this action.",
            "FORBIDDEN",
            request,
            List.of()
        );
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ProblemDetail handleMethodNotSupported(
        HttpRequestMethodNotSupportedException ex,
        HttpServletRequest request
    ) {
        return buildProblem(
            HttpStatus.METHOD_NOT_ALLOWED,
            URI.create("https://geopulse.dev/errors/method-not-allowed"),
            "Method Not Allowed",
            ex.getMessage(),
            "METHOD_NOT_ALLOWED",
            request,
            List.of()
        );
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ProblemDetail handleMediaTypeNotSupported(
        HttpMediaTypeNotSupportedException ex,
        HttpServletRequest request
    ) {
        return buildProblem(
            HttpStatus.UNSUPPORTED_MEDIA_TYPE,
            URI.create("https://geopulse.dev/errors/unsupported-media-type"),
            "Unsupported Media Type",
            ex.getMessage(),
            "UNSUPPORTED_MEDIA_TYPE",
            request,
            List.of()
        );
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ProblemDetail handleResourceNotFound(NoResourceFoundException ex, HttpServletRequest request) {
        return buildProblem(
            HttpStatus.NOT_FOUND,
            URI.create("https://geopulse.dev/errors/not-found"),
            "Not Found",
            ex.getMessage(),
            "NOT_FOUND",
            request,
            List.of()
        );
    }

    @ExceptionHandler(Exception.class)
    public ProblemDetail handleUnexpected(Exception ex, HttpServletRequest request) {
        String traceId = currentTraceId();
        log.error("Unhandled exception on path={} traceId={}", request.getRequestURI(), traceId, ex);
        Sentry.captureException(ex);
        return buildProblem(
            HttpStatus.INTERNAL_SERVER_ERROR,
            URI.create("https://geopulse.dev/errors/internal-error"),
            "Internal Server Error",
            "An unexpected error occurred. Use traceId when reporting this issue.",
            "INTERNAL_ERROR",
            request,
            List.of()
        );
    }

    private ProblemDetail buildProblem(
        HttpStatus status,
        URI type,
        String title,
        String detail,
        String errorCode,
        HttpServletRequest request,
        List<Map<String, String>> violations
    ) {
        ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, detail);
        problem.setType(type);
        problem.setTitle(title);
        problem.setInstance(URI.create(request.getRequestURI()));
        problem.setProperty("errorCode", errorCode);
        problem.setProperty("traceId", currentTraceId());
        problem.setProperty("timestamp", Instant.now().toString());
        if (!violations.isEmpty()) {
            problem.setProperty("violations", violations);
        }
        return problem;
    }

    private String currentTraceId() {
        if (tracer != null && tracer.currentSpan() != null) {
            return tracer.currentSpan().context().traceId();
        }
        return "none";
    }
}
