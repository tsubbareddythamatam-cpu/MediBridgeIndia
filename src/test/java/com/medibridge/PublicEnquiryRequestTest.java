package com.medibridge;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.validation.Validation;
import jakarta.validation.Validator;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

class PublicEnquiryRequestTest {
    private static jakarta.validation.ValidatorFactory validatorFactory;
    private static Validator validator;

    @BeforeAll
    static void setUp() {
        validatorFactory = Validation.buildDefaultValidatorFactory();
        validator = validatorFactory.getValidator();
    }

    @AfterAll
    static void tearDown() {
        validatorFactory.close();
    }

    @Test
    void acceptsCompleteEnquiryWithConsent() {
        PublicEnquiryRequest request = new PublicEnquiryRequest(
                "Example Patient", "patient@example.test", "KE", "+254 700 000 000",
                "treatment-mbi-heart", "Hyderabad", "Please contact me about coordination.", true,
                "123e4567-e89b-42d3-a456-426614174000", "WHATSAPP", "WITHIN_1_MONTH",
                false, "", System.currentTimeMillis() - 3000);

        assertThat(validator.validate(request)).isEmpty();
    }

    @Test
    void rejectsMissingConsentMalformedCountryAndInvalidPhone() {
        PublicEnquiryRequest request = new PublicEnquiryRequest(
                "Example Patient", "not-an-email", "India", "not-a-phone",
                "treatment-mbi-heart", "", "Please contact me about coordination.", false,
                "invalid", "SMS", "SOON", false, "", System.currentTimeMillis());

        assertThat(validator.validate(request))
                .extracting(violation -> violation.getPropertyPath().toString())
                .contains("email", "country", "phone", "preferredCity", "consentToProcess",
                        "clientRequestId", "consultationMethod", "travelTimeline");
    }

    @Test
    void countryCatalogIncludesCountriesBeyondTheOriginalTargetMarkets() {
        assertThat(MediBridgeCountries.all()).hasSizeGreaterThan(200);
        assertThat(MediBridgeCountries.name("IN")).isEqualTo("India");
        assertThat(MediBridgeCountries.name("JP")).isEqualTo("Japan");
        assertThat(MediBridgeCountries.all())
                .anySatisfy(country -> assertThat(country).containsEntry("code", "IN").containsEntry("callingCode", "+91"))
                .anySatisfy(country -> assertThat(country).containsEntry("code", "KE").containsEntry("callingCode", "+254"));
        assertThat(MediBridgeCountries.name("ZZ")).isNull();
    }
}
