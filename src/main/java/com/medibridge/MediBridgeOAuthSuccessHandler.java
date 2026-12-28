package com.medibridge;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.core.Authentication;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.web.authentication.AuthenticationSuccessHandler;
import org.springframework.stereotype.Component;

@Component
public class MediBridgeOAuthSuccessHandler implements AuthenticationSuccessHandler {
    public static final String MFA_COOKIE = "MB_MFA_CHALLENGE";
    private static final Logger log = LoggerFactory.getLogger(MediBridgeOAuthSuccessHandler.class);

    private final MediBridgeAccountService accounts;
    private final MediBridgeOtpService otpService;
    private final MediBridgeJwtService jwtService;
    private final boolean secureCookie;

    public MediBridgeOAuthSuccessHandler(
            MediBridgeAccountService accounts,
            MediBridgeOtpService otpService,
            MediBridgeJwtService jwtService,
            @Value("${MEDIBRIDGE_COOKIE_SECURE:false}") boolean secureCookie) {
        this.accounts = accounts;
        this.otpService = otpService;
        this.jwtService = jwtService;
        this.secureCookie = secureCookie;
    }

    @Override
    public void onAuthenticationSuccess(
            HttpServletRequest request, HttpServletResponse response, Authentication authentication)
            throws IOException, ServletException {
        if (!(authentication.getPrincipal() instanceof OidcUser oidcUser)) {
            response.sendError(HttpServletResponse.SC_UNAUTHORIZED, "Google OIDC sign-in did not return an OIDC identity.");
            return;
        }
        String destination;
        try {
            MediBridgeAccountService.Account account = accounts.resolveGoogleUser(oidcUser);
            if ("PATIENT".equals(account.role())) {
                jwtService.issueCookie(account, response);
                destination = "/portal.html";
            } else {
                String challengeId = otpService.issueStaffMfa(account);
                response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(MFA_COOKIE, challengeId)
                        .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/")
                        .maxAge(10 * 60).build().toString());
                destination = "/staff-login.html?mfa=required";
            }
        } catch (RuntimeException exception) {
            log.error("Google OAuth account setup failed, publicCode={}",
                    MediBridgeErrorCodes.ACCOUNT_SETUP_FAILED, exception);
            invalidateOAuthSession(request);
            response.sendRedirect("/?authError=" + MediBridgeErrorCodes.ACCOUNT_SETUP_FAILED);
            return;
        }
        invalidateOAuthSession(request);
        response.sendRedirect(destination);
    }

    private static void invalidateOAuthSession(HttpServletRequest request) {
        var session = request.getSession(false);
        if (session != null) session.invalidate();
    }
}
