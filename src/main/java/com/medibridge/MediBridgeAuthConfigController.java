package com.medibridge;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class MediBridgeAuthConfigController {
    private final boolean googleConfigured;
    private final boolean emailOtpConfigured;

    public MediBridgeAuthConfigController(
            @Value("${spring.security.oauth2.client.registration.google.client-id}") String clientId,
            @Value("${spring.security.oauth2.client.registration.google.client-secret}") String clientSecret,
            @Value("${MEDIBRIDGE_SMTP_HOST:${spring.mail.host:}}") String smtpHost,
            @Value("${MEDIBRIDGE_MAIL_FROM:${spring.mail.username:}}") String mailFrom) {
        this.googleConfigured = isConfigured(clientId) && isConfigured(clientSecret);
        this.emailOtpConfigured = smtpHost != null && !smtpHost.isBlank()
                && mailFrom != null && !mailFrom.isBlank();
    }

    @GetMapping("/config")
    public AuthConfig config() {
        return new AuthConfig(googleConfigured, emailOtpConfigured);
    }

    private static boolean isConfigured(String value) {
        return value != null && !value.isBlank()
                && !value.toLowerCase().contains("unconfigured")
                && !value.toLowerCase().contains("your-google-oauth");
    }

    public record AuthConfig(boolean googleConfigured, boolean emailOtpConfigured) {}
}
