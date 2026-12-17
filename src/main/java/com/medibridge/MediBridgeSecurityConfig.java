package com.medibridge;

import jakarta.servlet.http.Cookie;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.security.config.annotation.method.configuration.EnableMethodSecurity;
import org.springframework.security.config.annotation.web.builders.HttpSecurity;
import org.springframework.security.oauth2.server.resource.web.BearerTokenResolver;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.web.SecurityFilterChain;
import org.springframework.security.web.csrf.CookieCsrfTokenRepository;
import org.springframework.security.web.csrf.CsrfTokenRequestAttributeHandler;
import org.springframework.http.HttpHeaders;
import jakarta.servlet.http.HttpServletResponse;

@Configuration
@EnableMethodSecurity
public class MediBridgeSecurityConfig {
    @Bean
    PasswordEncoder passwordEncoder() {
        return new BCryptPasswordEncoder(12);
    }

    @Bean
    SecurityFilterChain securityFilterChain(
            HttpSecurity http,
            MediBridgeOAuthSuccessHandler successHandler,
            MediBridgeOAuthFailureHandler failureHandler,
            MediBridgeJwtService jwtService,
            MediBridgeJwtAuthenticationConverter jwtConverter)
            throws Exception {
        CookieCsrfTokenRepository csrfRepository = CookieCsrfTokenRepository.withHttpOnlyFalse();
        csrfRepository.setCookiePath("/");
        CsrfTokenRequestAttributeHandler csrfHandler = new CsrfTokenRequestAttributeHandler();
        http
                .csrf(csrf -> csrf.csrfTokenRepository(csrfRepository).csrfTokenRequestHandler(csrfHandler)
                        .ignoringRequestMatchers(request -> {
                            String authorization = request.getHeader("Authorization");
                            return authorization != null && authorization.startsWith("Bearer ");
                        }))
                .authorizeHttpRequests(authorize -> authorize
                        .requestMatchers("/", "/index.html", "/styles.css", "/app.js", "/landing.css", "/landing.js", "/favicon.ico", "/logo.png",
                                "/oauth2/**", "/login/**", "/api/v1/auth/csrf", "/api/v1/auth/otp/request",
                                "/api/v1/auth/otp/verify", "/api/v1/auth/otp/mfa/verify",
                                "/api/v1/auth/register/otp/request", "/api/v1/auth/register/otp/verify",
                                "/api/v1/auth/password/login", "/api/v1/auth/password/reset/request",
                                "/api/v1/auth/password/reset/verify",
                                "/api/v1/auth/config",
                                "/api/v1/hospitals", "/api/v1/treatments", "/api/v1/countries",
                                "/api/v1/sample-document").permitAll()
                        .requestMatchers(HttpMethod.POST, "/api/v1/public-enquiries").permitAll()
                        .anyRequest().authenticated())
                .exceptionHandling(errors -> errors
                        .authenticationEntryPoint((request, response, exception) ->
                                writeSecurityError(response, HttpStatus.UNAUTHORIZED.value(),
                                        MediBridgeErrorCodes.AUTHENTICATION_REQUIRED, "AUTHENTICATION_REQUIRED",
                                        "Sign in to continue."))
                        .accessDeniedHandler((request, response, exception) ->
                                writeSecurityError(response, HttpStatus.FORBIDDEN.value(),
                                        MediBridgeErrorCodes.ACCESS_DENIED, "ACCESS_DENIED",
                                        "You are not authorized to perform this action.")))
                .oauth2Login(oauth -> oauth.successHandler(successHandler).failureHandler(failureHandler))
                .oauth2ResourceServer(resource -> resource
                        .bearerTokenResolver(cookieOrHeaderBearerTokenResolver())
                        .jwt(jwt -> jwt.decoder(jwtService.decoder()).jwtAuthenticationConverter(jwtConverter)))
                .logout(logout -> logout
                        .logoutUrl("/api/v1/auth/logout")
                        .logoutSuccessHandler((request, response, authentication) -> {
                            jwtService.clearCookie(response);
                            jwtService.clearMfaCookie(response);
                            response.setStatus(HttpStatus.NO_CONTENT.value());
                        })
                        .invalidateHttpSession(true)
                        .deleteCookies("JSESSIONID", "XSRF-TOKEN"));
        return http.build();
    }

    @Bean
    BearerTokenResolver cookieOrHeaderBearerTokenResolver() {
        return request -> {
            String header = request.getHeader("Authorization");
            if (header != null && header.startsWith("Bearer ")) return header.substring(7);
            Cookie[] cookies = request.getCookies();
            if (cookies != null) {
                for (Cookie cookie : cookies) {
                    if (MediBridgeJwtService.COOKIE_NAME.equals(cookie.getName())) return cookie.getValue();
                }
            }
            return null;
        };
    }

    private static void writeSecurityError(HttpServletResponse response, int status, String code,
            String reason, String message)
            throws java.io.IOException {
        response.setStatus(status);
        response.setContentType("application/json");
        response.getWriter().write("{\"error\":{\"code\":\"" + code + "\",\"reason\":\"" + reason
                + "\",\"message\":\"" + message + "\",\"timestamp\":\""
                + java.time.Instant.now() + "\"}}");
    }
}
