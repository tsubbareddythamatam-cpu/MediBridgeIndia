package com.medibridge;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.List;
import javax.crypto.SecretKey;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtValidators;
import org.springframework.security.oauth2.core.OAuth2TokenValidator;
import org.springframework.security.oauth2.core.OAuth2TokenValidatorResult;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import jakarta.servlet.http.HttpServletResponse;

@Service
public class MediBridgeJwtService {
    public static final String COOKIE_NAME = "MB_ACCESS";
    private static final long TOKEN_MINUTES = 15;
    private final JwtEncoder encoder;
    private final SecretKey key;
    private final String issuer;
    private final boolean secureCookie;

    public MediBridgeJwtService(
            @Value("${medibridge.jwt.secret:}") String secret,
            @Value("${medibridge.jwt.issuer}") String issuer,
            @Value("${MEDIBRIDGE_COOKIE_SECURE:false}") boolean secureCookie) {
        byte[] keyBytes;
        try {
            keyBytes = Base64.getDecoder().decode(secret);
        } catch (IllegalArgumentException exception) {
            throw new IllegalStateException("MEDIBRIDGE_JWT_SECRET must be a Base64-encoded key of at least 32 bytes.");
        }
        if (keyBytes.length < 32) {
            throw new IllegalStateException("MEDIBRIDGE_JWT_SECRET must be a Base64-encoded key of at least 32 bytes.");
        }
        this.key = new SecretKeySpec(keyBytes, "HmacSHA256");
        this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
        this.issuer = issuer;
        this.secureCookie = secureCookie;
    }

    public JwtDecoder decoder() {
        NimbusJwtDecoder decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
        OAuth2TokenValidator<org.springframework.security.oauth2.jwt.Jwt> audienceValidator = jwt ->
                jwt.getAudience().contains("medibridgeindia-api")
                        ? OAuth2TokenValidatorResult.success()
                        : OAuth2TokenValidatorResult.failure(
                                new org.springframework.security.oauth2.core.OAuth2Error("invalid_token", "Invalid JWT audience.", null));
        decoder.setJwtValidator(new org.springframework.security.oauth2.core.DelegatingOAuth2TokenValidator<>(
                JwtValidators.createDefaultWithIssuer(issuer), audienceValidator));
        return decoder;
    }

    public void issueCookie(MediBridgeAccountService.Account account, HttpServletResponse response) {
        String token = issueToken(account);
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE_NAME, token)
                .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/")
                .maxAge(TOKEN_MINUTES * 60).build().toString());
    }

    public String issueToken(MediBridgeAccountService.Account account) {
        Instant now = Instant.now();
        JwtClaimsSet.Builder claims = JwtClaimsSet.builder()
                .issuer(issuer)
                .audience(List.of("medibridgeindia-api"))
                .subject(account.id())
                .issuedAt(now)
                .expiresAt(now.plus(TOKEN_MINUTES, ChronoUnit.MINUTES))
                .claim("email", account.email())
                .claim("roles", List.of(account.role()));
        if (account.hospitalId() != null) claims.claim("hospital_id", account.hospitalId());
        return encoder.encode(JwtEncoderParameters.from(
                JwsHeader.with(MacAlgorithm.HS256).build(), claims.build())).getTokenValue();
    }

    public void clearCookie(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(COOKIE_NAME, "")
                .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/").maxAge(0).build().toString());
    }

    public void clearMfaCookie(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(MediBridgeOAuthSuccessHandler.MFA_COOKIE, "")
                .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/").maxAge(0).build().toString());
    }

    public long tokenLifetimeMinutes() {
        return TOKEN_MINUTES;
    }
}
