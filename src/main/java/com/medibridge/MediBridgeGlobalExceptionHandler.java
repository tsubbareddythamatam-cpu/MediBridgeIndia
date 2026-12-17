package com.medibridge;

import jakarta.validation.ConstraintViolationException;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.security.core.AuthenticationException;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.servlet.NoHandlerFoundException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

@RestControllerAdvice
public class MediBridgeGlobalExceptionHandler {
    private static final Logger log = LoggerFactory.getLogger(MediBridgeGlobalExceptionHandler.class);

    @ExceptionHandler(ApiException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleApiException(ApiException exception) {
        HttpStatus status = HttpStatus.valueOf(exception.status());
        if (status.is5xxServerError()) log.error("Application error code={}", exception.code(), exception);
        return response(status, MediBridgeErrorCodes.APPLICATION_ERROR, exception.code(), exception.getMessage());
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class,
            MissingServletRequestParameterException.class, MethodArgumentNotValidException.class,
            ConstraintViolationException.class})
    public ResponseEntity<MediBridgeErrorResponse> handleInvalidRequest(Exception exception) {
        return response(HttpStatus.BAD_REQUEST, MediBridgeErrorCodes.INVALID_REQUEST, "INVALID_REQUEST",
                "The request is invalid or incomplete.");
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleUploadTooLarge(MaxUploadSizeExceededException exception) {
        return response(HttpStatus.PAYLOAD_TOO_LARGE, MediBridgeErrorCodes.PAYLOAD_TOO_LARGE,
                "PAYLOAD_TOO_LARGE", "Document exceeds the 1 MB upload limit.");
    }

    @ExceptionHandler(MultipartException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleMultipartError(MultipartException exception) {
        return response(HttpStatus.BAD_REQUEST, MediBridgeErrorCodes.INVALID_MULTIPART,
                "INVALID_MULTIPART_REQUEST", "The uploaded file request is invalid.");
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleUnsupportedMediaType(HttpMediaTypeNotSupportedException exception) {
        return response(HttpStatus.UNSUPPORTED_MEDIA_TYPE, MediBridgeErrorCodes.UNSUPPORTED_MEDIA_TYPE,
                "UNSUPPORTED_MEDIA_TYPE",
                "This endpoint does not accept the supplied content type.");
    }

    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleUnsupportedMethod(HttpRequestMethodNotSupportedException exception) {
        return response(HttpStatus.METHOD_NOT_ALLOWED, MediBridgeErrorCodes.METHOD_NOT_ALLOWED, "METHOD_NOT_ALLOWED",
                "This HTTP method is not supported for the requested resource.");
    }

    @ExceptionHandler(NoHandlerFoundException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleNotFound(NoHandlerFoundException exception) {
        return response(HttpStatus.NOT_FOUND, MediBridgeErrorCodes.NOT_FOUND, "NOT_FOUND",
                "The requested resource was not found.");
    }

    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleMissingResource(NoResourceFoundException exception) {
        return response(HttpStatus.NOT_FOUND, MediBridgeErrorCodes.NOT_FOUND, "NOT_FOUND",
                "The requested resource was not found.");
    }

    @ExceptionHandler(DataIntegrityViolationException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleDataIntegrity(DataIntegrityViolationException exception) {
        String requestId = UUID.randomUUID().toString();
        log.warn("Database constraint rejected requestId={}", requestId, exception);
        return response(HttpStatus.CONFLICT, MediBridgeErrorCodes.DATA_CONFLICT, "DATA_CONFLICT",
                "The change conflicts with existing data or a database constraint.");
    }

    @ExceptionHandler(AuthenticationException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleAuthentication(AuthenticationException exception) {
        return response(HttpStatus.UNAUTHORIZED, MediBridgeErrorCodes.AUTHENTICATION_REQUIRED,
                "AUTHENTICATION_REQUIRED", "Authentication could not be completed.");
    }

    @ExceptionHandler(AccessDeniedException.class)
    public ResponseEntity<MediBridgeErrorResponse> handleAccessDenied(AccessDeniedException exception) {
        return response(HttpStatus.FORBIDDEN, MediBridgeErrorCodes.ACCESS_DENIED, "ACCESS_DENIED",
                "You are not authorized to perform this action.");
    }

    @ExceptionHandler(Exception.class)
    public ResponseEntity<MediBridgeErrorResponse> handleUnexpected(Exception exception) {
        String requestId = UUID.randomUUID().toString();
        log.error("Unhandled request failure requestId={}", requestId, exception);
        return response(HttpStatus.INTERNAL_SERVER_ERROR, MediBridgeErrorCodes.INTERNAL_ERROR, "INTERNAL_ERROR",
                "An unexpected error occurred. Reference: " + requestId);
    }

    private static ResponseEntity<MediBridgeErrorResponse> response(
            HttpStatus status, String code, String reason, String message) {
        return ResponseEntity.status(status).body(MediBridgeErrorResponse.of(code, reason, message));
    }
}
