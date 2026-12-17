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
        @AssertTrue boolean consentToProcess) {
}
