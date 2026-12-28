/*
package com.medibridge;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.header;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.jsonPath;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.method;
import static org.springframework.test.web.client.match.MockRestRequestMatchers.requestTo;
import static org.springframework.test.web.client.response.MockRestResponseCreators.withSuccess;

import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.test.web.client.MockRestServiceServer;
import org.springframework.web.client.RestClient;

class PublicEnquiryWhatsAppServiceTest {
    private static final PublicEnquiryRequest REQUEST = new PublicEnquiryRequest(
            "Example Patient", "patient@example.test", "KE", "+254 700 000 000",
            "treatment-mbi-heart", "Hyderabad", "Please contact me.", true,
            "123e4567-e89b-42d3-a456-426614174000", "WHATSAPP", "WITHIN_1_MONTH",
            false, "", System.currentTimeMillis() - 3000);

    @Test
    void sendsApprovedTemplateNotificationsToPatientAndTeam() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        String endpoint = "https://graph.facebook.com/v23.0/123456/messages";
        server.expect(requestTo(endpoint))
                .andExpect(method(HttpMethod.POST))
                .andExpect(header(HttpHeaders.AUTHORIZATION, "Bearer test-token"))
                .andExpect(jsonPath("$.to").value("919876543210"))
                .andExpect(jsonPath("$.template.name").value("team_template"))
                .andExpect(jsonPath("$.template.components[0].parameters[2].text").value("MB-2026-ABC123"))
                .andRespond(withSuccess());
        server.expect(requestTo(endpoint))
                .andExpect(method(HttpMethod.POST))
                .andExpect(jsonPath("$.to").value("254700000000"))
                .andExpect(jsonPath("$.template.name").value("patient_template"))
                .andExpect(jsonPath("$.template.components[0].parameters[1].text").value("MB-2026-ABC123"))
                .andRespond(withSuccess());

        assertThat(serviceFor(builder, "+919876543210").sendNotifications(REQUEST, "MB-2026-ABC123")).isTrue();

        server.verify();
    }

    @Test
    void reportsFailureWhenMetaRejectsOneNotification() {
        RestClient.Builder builder = RestClient.builder();
        MockRestServiceServer server = MockRestServiceServer.bindTo(builder).build();
        String endpoint = "https://graph.facebook.com/v23.0/123456/messages";
        server.expect(requestTo(endpoint)).andRespond(withSuccess());
        server.expect(requestTo(endpoint)).andRespond(
                org.springframework.test.web.client.response.MockRestResponseCreators.withServerError());

        assertThat(serviceFor(builder, "+919876543210").sendNotifications(REQUEST, "MB-2026-ABC123")).isFalse();

        server.verify();
    }

    private static PublicEnquiryWhatsAppService serviceFor(RestClient.Builder builder, String teamPhone) {
        return new PublicEnquiryWhatsAppService(
                builder,
                "https://graph.facebook.com",
                "v23.0",
                "123456",
                "test-token",
                teamPhone,
                "patient_template",
                "team_template",
                "en");
    }
}

*/
