package com.medibridge;

import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.util.Locale;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.core.AuthenticationException;
import org.springframework.security.oauth2.core.OAuth2AuthenticationException;
import org.springframework.security.web.authentication.AuthenticationFailureHandler;
import org.springframework.stereotype.Component;

@Component
public class MediBridgeOAuthFailureHandler implements AuthenticationFailureHandler {
    private static final Logger log = LoggerFactory.getLogger(MediBridgeOAuthFailureHandler.class);

    @Override
    public void onAuthenticationFailure(HttpServletRequest request, HttpServletResponse response,
            AuthenticationException exception) throws IOException, ServletException {
        String code = isInvalidClient(exception)
                ? MediBridgeErrorCodes.GOOGLE_INVALID_CLIENT : MediBridgeErrorCodes.GOOGLE_SIGN_IN_FAILED;
        log.warn("Google OAuth sign-in failed, publicCode={}", code);
        response.sendRedirect("/?authError=" + code);
    }

    private static boolean isInvalidClient(AuthenticationException exception) {
        Throwable cause = exception;
        while (cause != null) {
            if (cause instanceof OAuth2AuthenticationException oauthException
                    && "invalid_client".equals(oauthException.getError().getErrorCode())) {
                return true;
            }
            String message = cause.getMessage();
            if (message != null && message.toLowerCase(Locale.ROOT).contains("invalid_client")) return true;
            cause = cause.getCause();
        }
        return false;
    }
}
