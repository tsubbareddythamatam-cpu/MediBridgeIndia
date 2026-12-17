package com.medibridge;

import java.time.Instant;

public record MediBridgeErrorResponse(ErrorDetail error) {
    public record ErrorDetail(String code, String reason, String message, Instant timestamp) {}

    public static MediBridgeErrorResponse of(String code, String reason, String message) {
        return new MediBridgeErrorResponse(new ErrorDetail(code, reason, message, Instant.now()));
    }
}
