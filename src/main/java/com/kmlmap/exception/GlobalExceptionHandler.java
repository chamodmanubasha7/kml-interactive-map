package com.kmlmap.exception;

import com.kmlmap.config.KmlProperties;
import com.kmlmap.dto.ApiError;
import com.kmlmap.service.FileNames;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.transaction.CannotCreateTransactionException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.HandlerMethodValidationException;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.net.ConnectException;
import java.sql.SQLException;
import java.sql.SQLRecoverableException;
import java.sql.SQLTransientConnectionException;
import java.time.Instant;
import java.util.Locale;
import java.util.Map;

/**
 * Turns every exception thrown while handling an API request into a JSON
 * {@link ApiError} with a fitting HTTP status, so the frontend always gets an
 * answer it can show. Unexpected errors are logged with their stack trace on
 * the server; the visitor only sees a safe, general message.
 *
 * <p>Requests outside {@code /api} (web pages) keep Spring Boot's normal error
 * pages ({@code static/error/404.html}, {@code static/error/5xx.html}).</p>
 */
@RestControllerAdvice
public class GlobalExceptionHandler {

    private static final Logger log = LoggerFactory.getLogger(GlobalExceptionHandler.class);

    private final KmlProperties kmlProperties;

    public GlobalExceptionHandler(KmlProperties kmlProperties) {
        this.kmlProperties = kmlProperties;
    }

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<ApiError> handleApi(ApiException e, HttpServletRequest request) {
        ResponseEntity<ApiError> response = error(e.getStatus(), e.getCode(), e.getMessage(), request, e.getDetails());
        if (e.getStatus() == HttpStatus.TOO_MANY_REQUESTS && e.getDetails() != null
                && e.getDetails().get("retryAfterSeconds") != null) {
            return ResponseEntity.status(response.getStatusCode()).headers(response.getHeaders())
                    .header("Retry-After", String.valueOf(e.getDetails().get("retryAfterSeconds")))
                    .body(response.getBody());
        }
        return response;
    }

    /** Two requests changed the same row at the same time (e.g. the same email address registered twice). */
    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<ApiError> handleConflict(DataIntegrityViolationException e, HttpServletRequest request) {
        log.warn("Conflicting change on {} {}: {}", request.getMethod(), request.getRequestURI(),
                e.getMostSpecificCause().getMessage());
        return error(HttpStatus.CONFLICT, "CONFLICT",
                "This change conflicts with another change made at the same time. Please try again.", request, null);
    }

    /**
     * Spring reports every size limit of the upload as "max upload size exceeded", including
     * Tomcat's limit for the size of a part's headers (server.tomcat.max-part-header-size), which
     * an extremely long file name exceeds. That case must not be reported as "file too large".
     */
    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiError> handleTooLarge(MaxUploadSizeExceededException e, HttpServletRequest request) {
        if (anyCauseMentions(e, "header")) {
            log.warn("Upload refused, part header too large: {}", e.getMostSpecificCause().getMessage());
            return error(HttpStatus.BAD_REQUEST, "FILE_NAME_TOO_LONG",
                    "The file name is too long. Rename the file to a shorter name and upload it again.", request, null);
        }
        return error(HttpStatus.CONTENT_TOO_LARGE, "FILE_TOO_LARGE", "The file is larger than the upload limit of "
                + FileNames.formatSize(kmlProperties.maxFileSize().toBytes()) + ".", request, null);
    }

    private static boolean anyCauseMentions(Throwable error, String word) {
        Throwable cause = error;
        for (int depth = 0; cause != null && depth < 20; depth++, cause = cause.getCause()) {
            String message = cause.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains(word)) {
                return true;
            }
        }
        return false;
    }

    @ExceptionHandler(MissingServletRequestPartException.class)
    public ResponseEntity<ApiError> handleMissingPart(MissingServletRequestPartException e, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "FILE_MISSING",
                "No file was received. Send the KML file in the form field \"" + e.getRequestPartName() + "\".", request, null);
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<ApiError> handleMultipart(MultipartException e, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_UPLOAD",
                "The upload could not be read. Send the file as multipart/form-data.", request, null);
    }

    @ExceptionHandler({MethodArgumentTypeMismatchException.class, MissingServletRequestParameterException.class})
    public ResponseEntity<ApiError> handleBadParameter(Exception e, HttpServletRequest request) {
        String message = e instanceof MethodArgumentTypeMismatchException m
                ? "The value of \"" + m.getName() + "\" is not valid."
                : "Missing parameter \"" + ((MissingServletRequestParameterException) e).getParameterName() + "\".";
        return error(HttpStatus.BAD_REQUEST, "INVALID_PARAMETER", message, request, null);
    }

    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiError> handleUnreadable(HttpMessageNotReadableException e, HttpServletRequest request) {
        return error(HttpStatus.BAD_REQUEST, "INVALID_JSON", "The request body is missing or is not valid JSON.", request, null);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiError> handleInvalidBody(MethodArgumentNotValidException e, HttpServletRequest request) {
        FieldError field = e.getBindingResult().getFieldError();
        if (field == null) {
            return error(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", "The request is not valid.", request, null);
        }
        // details.field tells the page which input to mark
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", field.getDefaultMessage(), request,
                Map.of("field", field.getField()));
    }

    @ExceptionHandler(HandlerMethodValidationException.class)
    public ResponseEntity<ApiError> handleInvalidArguments(HandlerMethodValidationException e, HttpServletRequest request) {
        String message = e.getAllErrors().stream().findFirst()
                .map(err -> err.getDefaultMessage()).orElse("The request is not valid.");
        return error(HttpStatus.BAD_REQUEST, "VALIDATION_FAILED", message, request, null);
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiError> handleMediaType(HttpMediaTypeNotSupportedException e, HttpServletRequest request) {
        return error(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "UNSUPPORTED_MEDIA_TYPE",
                "This content type is not accepted here.", request, null);
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiError> handleMethod(HttpRequestMethodNotSupportedException e,
                                                 HttpServletRequest request) throws Exception {
        if (!isApi(request)) {
            throw e;
        }
        return error(HttpStatus.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED",
                "The method " + e.getMethod() + " is not allowed here.", request, null);
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiError> handleNotFound(NoResourceFoundException e, HttpServletRequest request) throws Exception {
        if (!isApi(request)) {
            throw e; // a web page: Spring Boot shows static/error/404.html
        }
        return error(HttpStatus.NOT_FOUND, "NOT_FOUND", "There is no API endpoint at this address.", request, null);
    }

    @ExceptionHandler({DataAccessResourceFailureException.class, CannotCreateTransactionException.class})
    public ResponseEntity<ApiError> handleDatabaseDown(Exception e, HttpServletRequest request) {
        return databaseUnavailable(e, request);
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiError> handleUnexpected(Exception e, HttpServletRequest request) throws Exception {
        if (!isApi(request)) {
            throw e;
        }
        if (isDatabaseUnavailable(e)) {
            return databaseUnavailable(e, request);
        }
        log.error("Unexpected error on {} {}", request.getMethod(), request.getRequestURI(), e);
        return error(HttpStatus.INTERNAL_SERVER_ERROR, "INTERNAL_ERROR",
                "An unexpected server error occurred. The details are in the server log.", request, null);
    }

    private ResponseEntity<ApiError> databaseUnavailable(Exception e, HttpServletRequest request) {
        log.warn("Database unavailable during {} {}: {}", request.getMethod(), request.getRequestURI(), e.getMessage());
        return error(HttpStatus.SERVICE_UNAVAILABLE, "DATABASE_UNAVAILABLE",
                "The database is not reachable right now. Your data is safe; please try again in a moment.", request, null);
    }

    /** True when the exception (or one of its causes) means the database could not be reached. */
    static boolean isDatabaseUnavailable(Throwable e) {
        for (Throwable t = e; t != null; t = t.getCause() == t ? null : t.getCause()) {
            if (t instanceof DataAccessResourceFailureException || t instanceof CannotCreateTransactionException
                    || t instanceof SQLTransientConnectionException || t instanceof SQLRecoverableException
                    || t instanceof ConnectException) {
                return true;
            }
            // SQL state class 08 = connection exception
            if (t instanceof SQLException sql && sql.getSQLState() != null && sql.getSQLState().startsWith("08")) {
                return true;
            }
        }
        return false;
    }

    private static boolean isApi(HttpServletRequest request) {
        return request.getRequestURI().startsWith(request.getContextPath() + "/api/");
    }

    private static ResponseEntity<ApiError> error(HttpStatus status, String code, String message,
                                                  HttpServletRequest request, Map<String, Object> details) {
        ApiError body = new ApiError(status.value(), code, message, request.getRequestURI(), Instant.now(), details);
        return ResponseEntity.status(status).cacheControl(CacheControl.noStore()).body(body);
    }
}
