/*
package com.medibridge;

import com.google.i18n.phonenumbers.NumberParseException;
import com.google.i18n.phonenumbers.PhoneNumberUtil;
import com.google.i18n.phonenumbers.Phonenumber;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

@Service
public class PublicEnquiryWhatsAppService {
    private static final Logger LOGGER = LoggerFactory.getLogger(PublicEnquiryWhatsAppService.class);
    private static final PhoneNumberUtil PHONE_NUMBER_UTIL = PhoneNumberUtil.getInstance();

    private final RestClient restClient;
    private final String phoneNumberId;
    private final String teamPhone;
    private final String confirmationTemplate;
    private final String teamTemplate;
    private final String templateLanguage;
    private final String accessToken;

    public PublicEnquiryWhatsAppService(
            RestClient.Builder restClientBuilder,
            @Value("${medibridge.whatsapp.api-base-url}") String apiBaseUrl,
            @Value("${medibridge.whatsapp.api-version}") String apiVersion,
            @Value("${medibridge.whatsapp.phone-number-id:}") String phoneNumberId,
            @Value("${medibridge.whatsapp.access-token:}") String accessToken,
            @Value("${medibridge.whatsapp.team-phone:}") String teamPhone,
            @Value("${medibridge.whatsapp.confirmation-template}") String confirmationTemplate,
            @Value("${medibridge.whatsapp.team-template}") String teamTemplate,
            @Value("${medibridge.whatsapp.template-language}") String templateLanguage) {
        this.restClient = restClientBuilder.baseUrl(apiBaseUrl + "/" + apiVersion)
                .defaultHeader(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken)
                .defaultHeader(HttpHeaders.CONTENT_TYPE, MediaType.APPLICATION_JSON_VALUE)
                .build();
        this.phoneNumberId = phoneNumberId;
        this.accessToken = accessToken;
        this.teamPhone = teamPhone;
        this.confirmationTemplate = confirmationTemplate;
        this.teamTemplate = teamTemplate;
        this.templateLanguage = templateLanguage;
    }

    public boolean sendNotifications(PublicEnquiryRequest request, String reference) {
        if (phoneNumberId.isBlank() || accessToken.isBlank() || teamPhone.isBlank()) {
            LOGGER.warn("WhatsApp notifications unavailable for enquiry {}: configure the Meta WhatsApp API credentials and team phone",
                    reference);
            return false;
        }

        String patientPhone = normalizePhone(request.phone(), request.country());
        String countryName = MediBridgeCountries.name(request.country());
        boolean teamSent = sendTemplate(teamPhone,
                teamTemplate,
                List.of(request.name().trim(), countryName == null ? request.country() : countryName, reference),
                reference);
        boolean patientSent = patientPhone != null && sendTemplate(patientPhone,
                confirmationTemplate,
                List.of(request.name().trim(), reference),
                reference);
        if (patientPhone == null) {
            LOGGER.warn("WhatsApp confirmation unavailable for enquiry {}: patient phone is not a valid international number",
                    reference);
        }
        return teamSent && patientSent;
    }

    private boolean sendTemplate(String recipient, String template, List<String> parameters, String reference) {
        if (!recipient.matches("\\+?[1-9][0-9]{6,14}")) {
            LOGGER.warn("WhatsApp notification skipped for enquiry {}: configured recipient is not a valid international number",
                    reference);
            return false;
        }
        Map<String, Object> payload = Map.of(
                "messaging_product", "whatsapp",
                "to", recipient.replace("+", ""),
                "type", "template",
                "template", Map.of(
                        "name", template,
                        "language", Map.of("code", templateLanguage),
                        "components", List.of(Map.of(
                                "type", "body",
                                "parameters", parameters.stream()
                                        .map(value -> Map.of("type", "text", "text", value))
                                        .toList()))));
        try {
            restClient.post()
                    .uri("/{phoneNumberId}/messages", phoneNumberId)
                    .contentType(MediaType.APPLICATION_JSON)
                    .body(payload)
                    .retrieve()
                    .toBodilessEntity();
            return true;
        } catch (RestClientException exception) {
            LOGGER.error("Unable to send WhatsApp notification for enquiry {} ({})",
                    reference, exception.getClass().getSimpleName());
            return false;
        }
    }

    private String normalizePhone(String phone, String country) {
        try {
            Phonenumber.PhoneNumber parsed = PHONE_NUMBER_UTIL.parse(phone, country);
            if (!PHONE_NUMBER_UTIL.isValidNumber(parsed)) return null;
            return "+" + parsed.getCountryCode() + parsed.getNationalNumber();
        } catch (NumberParseException exception) {
            return null;
        }
    }
}

*/
