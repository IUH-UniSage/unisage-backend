package com.unisage.backend.exception;

import com.unisage.backend.dto.response.ApiResponse;
import com.unisage.backend.logging.RequestIds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.test.util.ReflectionTestUtils;
import org.springframework.web.multipart.MaxUploadSizeExceededException;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class GlobalExceptionHandlerTest {

    private final GlobalExceptionHandler handler = new GlobalExceptionHandler();

    @AfterEach
    void clearMdc() {
        MDC.clear();
    }

    @Test
    void maxUploadSizeExceeded_returnsClearBadRequest_insteadOfGenericServerError() {
        ReflectionTestUtils.setField(handler, "maxFileSize", "10MB");

        ResponseEntity<ApiResponse<Map<String, String>>> response =
                handler.handleMaxUploadSizeExceededException(new MaxUploadSizeExceededException(10_485_760L));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.FILE_SIZE_EXCEEDED.getCode());
        assertThat(response.getBody().message()).contains("10MB");
    }

    @Test
    void uncategorizedException_stillFallsBackToGenericServerError() {
        ResponseEntity<ApiResponse<Map<String, String>>> response =
                handler.handleUncategorizedException(new RuntimeException("boom"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.SYS_UNCATEGORIZED.getCode());
    }

    @Test
    void uncategorizedException_returnsTheRequestIdAsReference() {
        MDC.put(RequestIds.MDC_KEY, "req-ref-12345678");

        ResponseEntity<ApiResponse<Map<String, String>>> response =
                handler.handleUncategorizedException(new IllegalStateException("boom"));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.INTERNAL_SERVER_ERROR);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.SYS_UNCATEGORIZED.getCode());
        assertThat(response.getBody().message())
                .isEqualTo(ErrorCode.SYS_UNCATEGORIZED.getMessage() + " (Mã tham chiếu: req-ref-12345678)");
        assertThat(response.getBody().data()).containsExactlyEntriesOf(Map.of("reference", "req-ref-12345678"));
        assertThat(response.getBody().errors()).isNull();
    }

    @Test
    void uncategorizedException_outsideARequest_stillGivesAReference() {
        ResponseEntity<ApiResponse<Map<String, String>>> response =
                handler.handleUncategorizedException(new RuntimeException("boom"));

        assertThat(response.getBody()).isNotNull();
        String reference = response.getBody().data().get("reference");
        assertThat(RequestIds.isValid(reference)).isTrue();
        assertThat(response.getBody().message()).endsWith("(Mã tham chiếu: " + reference + ")");
    }

    @Test
    void unreadableBody_returnsValidationError_insteadOfGenericServerError() {
        ResponseEntity<ApiResponse<Map<String, String>>> response = handler.handleNotReadable(
                new org.springframework.http.converter.HttpMessageNotReadableException(
                        "bad enum", new org.springframework.mock.http.MockHttpInputMessage(new byte[0])));

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.VALIDATION_ERROR.getCode());
    }

    @Test
    void parameterTypeMismatch_returnsValidationErrorNamingTheParameter() {
        var exception = new org.springframework.web.method.annotation.MethodArgumentTypeMismatchException(
                "FOO", com.unisage.backend.entity.enums.UserStatus.class, "status", null,
                new IllegalArgumentException("No enum constant"));

        ResponseEntity<ApiResponse<Void>> response = handler.handleTypeMismatch(exception);

        assertThat(response.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(response.getBody()).isNotNull();
        assertThat(response.getBody().code()).isEqualTo(ErrorCode.VALIDATION_ERROR.getCode());
        assertThat(response.getBody().errors()).containsOnlyKeys("status");
    }
}
