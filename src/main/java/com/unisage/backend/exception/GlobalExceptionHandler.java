package com.unisage.backend.exception;

import com.unisage.backend.dto.response.ApiResponse;
import com.unisage.backend.logging.RequestIds;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.validation.FieldError;
import org.springframework.web.HttpMediaTypeNotSupportedException;
import org.springframework.web.HttpRequestMethodNotSupportedException;
import org.springframework.web.bind.MissingServletRequestParameterException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.servlet.resource.NoResourceFoundException;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

@Slf4j
@RestControllerAdvice
@RequiredArgsConstructor
public class GlobalExceptionHandler {

    @Value("${spring.servlet.multipart.max-file-size}")
    private String maxFileSize;

    @ExceptionHandler(AppException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleAppException(AppException exception) {
        ErrorCode errorCode = exception.getErrorCode();

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(errorCode.getCode(), errorCode.getMessage(), exception.getErrors()));
    }

    /**
     * A path with no matching handler mapping (e.g. a profile-gated controller, such as
     * {@code /internal/test/registry/reset}, absent from this profile's context) falls through to
     * Spring's static-resource handler, which throws this instead of Spring MVC's older
     * "no handler found" 404 — without this handler it would otherwise hit the generic
     * {@link #handleUncategorizedException} below and wrongly answer 500.
     */
    @ExceptionHandler(NoResourceFoundException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleNoResourceFound(
            NoResourceFoundException exception) {

        ErrorCode errorCode = ErrorCode.ROUTE_NOT_FOUND;

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(errorCode.getCode(), errorCode.getMessage(), null));
    }

    /**
     * A known path called with the wrong method (e.g. {@code GET /auth/login}) is the client's
     * fault: 405 with an {@code Allow} header, not the generic 500 below. Bots probing endpoints
     * would otherwise fire the HTTP 5xx and ERROR-log alerts.
     */
    @ExceptionHandler(HttpRequestMethodNotSupportedException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleMethodNotSupported(
            HttpRequestMethodNotSupportedException exception) {

        ErrorCode errorCode = ErrorCode.METHOD_NOT_ALLOWED;
        Set<HttpMethod> supported = exception.getSupportedHttpMethods();
        ResponseEntity.BodyBuilder response = ResponseEntity.status(errorCode.getHttpStatus());
        if (supported != null && !supported.isEmpty()) {
            response.header(HttpHeaders.ALLOW, supported.stream()
                    .map(HttpMethod::name)
                    .sorted()
                    .collect(Collectors.joining(", ")));
        }

        return response.body(ApiResponse.error(errorCode.getCode(), errorCode.getMessage(), null));
    }

    @ExceptionHandler(HttpMediaTypeNotSupportedException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleMediaTypeNotSupported(
            HttpMediaTypeNotSupportedException exception) {

        ErrorCode errorCode = ErrorCode.UNSUPPORTED_MEDIA_TYPE;

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(errorCode.getCode(), errorCode.getMessage(), null));
    }

    /** A required query parameter that is missing: 400 naming the parameter. */
    @ExceptionHandler(MissingServletRequestParameterException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleMissingParameter(
            MissingServletRequestParameterException exception) {

        ErrorCode errorCode = ErrorCode.VALIDATION_ERROR;
        Map<String, String> errors = Map.of(exception.getParameterName(), "Thiếu tham số bắt buộc.");

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(errorCode.getCode(), errorCode.getMessage(), errors));
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleValidationException(
            MethodArgumentNotValidException exception) {

        ErrorCode errorCode = ErrorCode.VALIDATION_ERROR;
        Map<String, String> errors = new HashMap<>();

        exception.getBindingResult().getAllErrors().forEach(error -> {
            String fieldName = error instanceof FieldError fieldError
                    ? fieldError.getField()
                    : error.getObjectName();

            String errorMessage = error.getDefaultMessage();
            errors.put(fieldName, errorMessage);
        });

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(errorCode.getCode(), errorCode.getMessage(), errors));
    }

    /**
     * Malformed JSON, or a value Jackson cannot bind (e.g. an unknown enum constant such as
     * {@code "verdict": "MAYBE"}), is the client's fault - answer 400 instead of falling through to
     * the generic 500 handler below.
     */
    @ExceptionHandler(HttpMessageNotReadableException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleNotReadable(
            HttpMessageNotReadableException exception) {

        ErrorCode errorCode = ErrorCode.VALIDATION_ERROR;

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(errorCode.getCode(), errorCode.getMessage(), null));
    }

    /**
     * A query/path parameter that doesn't convert ({@code ?status=FOO}, {@code ?roleId=abc},
     * {@code ?page=x}) is a bad filter, not a server error: 400 with the parameter name.
     */
    @ExceptionHandler(MethodArgumentTypeMismatchException.class)
    public ResponseEntity<ApiResponse<Void>> handleTypeMismatch(
            MethodArgumentTypeMismatchException exception) {

        ErrorCode errorCode = ErrorCode.VALIDATION_ERROR;
        Map<String, String> errors = Map.of(exception.getName(), "Giá trị không hợp lệ.");

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(errorCode.getCode(), errorCode.getMessage(), errors));
    }

    @ExceptionHandler(MaxUploadSizeExceededException.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleMaxUploadSizeExceededException(
            MaxUploadSizeExceededException exception) {

        ErrorCode errorCode = ErrorCode.FILE_SIZE_EXCEEDED;
        String message = "Kích thước file vượt quá giới hạn cho phép (tối đa " + maxFileSize + ").";

        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(ApiResponse.error(errorCode.getCode(), message, null));
    }

    /**
     * Anything unhandled: logged with its stack trace and answered with the request ID as a
     * reference the user can quote, so the matching log lines (gateway, backend, agent) can be
     * grepped. The ID normally comes from {@code RequestIdFilter}; outside a request a fresh one
     * is minted so the reference is never empty.
     */
    @ExceptionHandler(Exception.class)
    public ResponseEntity<ApiResponse<Map<String, String>>> handleUncategorizedException(
            Exception exception) {

        ErrorCode errorCode = ErrorCode.SYS_UNCATEGORIZED;
        String requestId = RequestIds.current();
        if (requestId == null) {
            requestId = RequestIds.generate();
        }

        log.error("Unhandled exception (ref={})", requestId, exception);

        String message = errorCode.getMessage() + " (Mã tham chiếu: " + requestId + ")";
        return ResponseEntity
                .status(errorCode.getHttpStatus())
                .body(new ApiResponse<>(errorCode.getCode(), message, Map.of("reference", requestId), null));
    }
}
