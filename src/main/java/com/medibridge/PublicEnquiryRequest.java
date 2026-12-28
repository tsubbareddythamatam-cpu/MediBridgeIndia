package com.medibridge;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record PublicEnquiryRequest(
        @NotBlank @Size(max = 120) String name,
        @NotBlank @Email @Size(max = 254) String email,
        @NotBlank @Pattern(regexp = "[A-Z]{2}") String country,
        @NotBlank @Pattern(regexp = "\\+?[0-9][0-9 ()-]{6,24}") String phone,
        @NotBlank @Size(max = 50) String treatmentId,
        @NotBlank @Size(max = 100) String preferredCity,
        @NotBlank @Size(max = 1000) String message,
        @AssertTrue boolean consentToProcess,
        @NotBlank @Pattern(regexp = "[0-9a-fA-F]{8}-[0-9a-fA-F]{4}-[1-8][0-9a-fA-F]{3}-[89aAbB][0-9a-fA-F]{3}-[0-9a-fA-F]{12}") String clientRequestId,
        @NotBlank @Pattern(regexp = "WHATSAPP|PHONE|EMAIL|VIDEO_CALL") String consultationMethod,
        @NotBlank @Pattern(regexp = "ASAP|WITHIN_1_MONTH|1_TO_3_MONTHS|OVER_3_MONTHS|UNSURE") String travelTimeline,
        boolean consentToShareWithHospital,
        @Size(max = 200) String website,
        long formStartedAt) {
}
