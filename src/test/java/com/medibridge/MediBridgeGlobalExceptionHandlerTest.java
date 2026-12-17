package com.medibridge;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

class MediBridgeGlobalExceptionHandlerTest {
    private final MediBridgeGlobalExceptionHandler handler = new MediBridgeGlobalExceptionHandler();

    @Test
    void applicationErrorsUseStableCodeAndUtcTimestamp() {
        ResponseEntity<MediBridgeErrorResponse> response =
                handler.handleApiException(new ApiException(400, "VALIDATION_ERROR", "Invalid request."));

        assertEquals(HttpStatus.BAD_REQUEST, response.getStatusCode());
        assertEquals("mbi_010", response.getBody().error().code());
        assertEquals("VALIDATION_ERROR", response.getBody().error().reason());
        assertNotNull(response.getBody().error().timestamp());
    }

    @Test
    void unexpectedErrorsDoNotExposeInternalExceptionDetails() {
        ResponseEntity<MediBridgeErrorResponse> response =
                handler.handleUnexpected(new IllegalStateException("database password must not be returned"));

        assertEquals(HttpStatus.INTERNAL_SERVER_ERROR, response.getStatusCode());
        assertEquals("mbi_011", response.getBody().error().code());
        assertEquals("INTERNAL_ERROR", response.getBody().error().reason());
        org.junit.jupiter.api.Assertions.assertFalse(
                response.getBody().error().message().contains("database password"));
        assertNotNull(response.getBody().error().timestamp());
    }
}
