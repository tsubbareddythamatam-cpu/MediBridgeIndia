package com.medibridge;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record PublicEnquiryStatusRequest(
        @NotBlank @Pattern(regexp = "NEW|CONTACTED|CLOSED") String status) {
}
