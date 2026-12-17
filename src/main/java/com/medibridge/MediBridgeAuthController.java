package com.medibridge;

import jakarta.servlet.http.Cookie;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.util.Arrays;
import java.util.Map;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.security.web.csrf.CsrfToken;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/v1/auth")
public class MediBridgeAuthController {
    private final MediBridgeAccountService accounts;
    private final MediBridgeOtpService otpService;
    private final MediBridgeJwtService jwtService;
    private final boolean secureCookie;

    public MediBridgeAuthController(
            MediBridgeAccountService accounts,
            MediBridgeOtpService otpService,
            MediBridgeJwtService jwtService,
            @Value("${MEDIBRIDGE_COOKIE_SECURE:false}") boolean secureCookie) {
        this.accounts = accounts;
        this.otpService = otpService;
        this.jwtService = jwtService;
        this.secureCookie = secureCookie;
    }

    @GetMapping("/csrf")
    public Map<String, String> csrf(CsrfToken token) {
        return Map.of("token", token.getToken());
    }

    @PostMapping("/otp/request")
    public ResponseEntity<Map<String, Object>> requestOtp(@RequestBody Map<String, Object> body) {
        otpService.requestPatientOtp(body.get("email") instanceof String email ? email : null);
        return ResponseEntity.accepted().body(Map.of("message",
                "If this address can sign in as a patient, a one-time code has been sent."));
    }

    @PostMapping("/register/otp/request")
    public ResponseEntity<Map<String, Object>> requestRegistrationOtp(@RequestBody Map<String, Object> body) {
        otpService.requestPatientRegistrationOtp(body.get("email") instanceof String email ? email : null);
        return ResponseEntity.accepted().body(Map.of("message",
                "If this email is eligible, a registration code has been sent."));
    }

    @PostMapping("/register/otp/verify")
    public Map<String, Object> verifyRegistrationOtp(
            @RequestBody Map<String, Object> body, HttpServletResponse response) {
        String email = body.get("email") instanceof String text ? text : null;
        String code = body.get("code") instanceof String text ? text : null;
        String password = body.get("password") instanceof String text ? text : null;
        MediBridgeAccountService.Account account = password == null
                ? otpService.verifyPatientRegistrationOtp(email, code)
                : otpService.verifyPatientRegistrationOtp(email, code, password);
        jwtService.issueCookie(account, response);
        return accountResponse(account);
    }

    @PostMapping("/otp/verify")
    public Map<String, Object> verifyPatientOtp(
            @RequestBody Map<String, Object> body, HttpServletResponse response) {
        String email = body.get("email") instanceof String text ? text : null;
        String code = body.get("code") instanceof String text ? text : null;
        MediBridgeAccountService.Account account = otpService.verifyPatientOtp(email, code);
        jwtService.issueCookie(account, response);
        return accountResponse(account);
    }

    @PostMapping("/password/login")
    public Map<String, Object> passwordLogin(
            @RequestBody Map<String, Object> body, HttpServletResponse response) {
        String email = body.get("email") instanceof String text ? text : null;
        String password = body.get("password") instanceof String text ? text : null;
        MediBridgeAccountService.Account account = accounts.authenticatePatient(email, password);
        jwtService.issueCookie(account, response);
        return accountResponse(account);
    }

    @PostMapping("/password/reset/request")
    public ResponseEntity<Map<String, Object>> requestPasswordReset(@RequestBody Map<String, Object> body) {
        otpService.requestPatientPasswordResetOtp(body.get("email") instanceof String email ? email : null);
        return ResponseEntity.accepted().body(Map.of("message",
                "If this email has an active account, a password reset code has been sent."));
    }

    @PostMapping("/password/reset/verify")
    public Map<String, Object> verifyPasswordReset(
            @RequestBody Map<String, Object> body, HttpServletResponse response) {
        String email = body.get("email") instanceof String text ? text : null;
        String code = body.get("code") instanceof String text ? text : null;
        String password = body.get("password") instanceof String text ? text : null;
        MediBridgeAccountService.Account account =
                otpService.verifyPatientPasswordResetOtp(email, code, password);
        jwtService.issueCookie(account, response);
        return accountResponse(account);
    }

    @PostMapping("/otp/mfa/verify")
    public Map<String, Object> verifyStaffMfa(
            @RequestBody Map<String, Object> body,
            HttpServletRequest request,
            HttpServletResponse response) {
        String code = body.get("code") instanceof String text ? text : null;
        String challenge = cookie(request, MediBridgeOAuthSuccessHandler.MFA_COOKIE);
        MediBridgeAccountService.Account account = otpService.verifyStaffOtp(challenge, code);
        jwtService.issueCookie(account, response);
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(MediBridgeOAuthSuccessHandler.MFA_COOKIE, "")
                .httpOnly(true).secure(secureCookie).sameSite("Strict").path("/").maxAge(0).build().toString());
        return accountResponse(account);
    }

    @GetMapping("/me")
    public Map<String, Object> me(Authentication authentication) {
        MediBridgeIdentity identity = MediBridgeIdentity.from(authentication);
        return Map.of("id", identity.id(), "email", identity.email(),
                "role", identity.role(), "roles", identity.roles(),
                "hospitalId", identity.hospitalId() == null ? "" : identity.hospitalId());
    }

    @PostMapping("/accounts")
    public ResponseEntity<Map<String, Object>> createStaffAccount(
            @RequestBody Map<String, Object> body, Authentication authentication) {
        requireRole(authentication, "ADMIN");
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(Map.of("account", accountResponse(accounts.provisionStaff(body))));
    }

    private static Map<String, Object> accountResponse(MediBridgeAccountService.Account account) {
        return Map.of("id", account.id(), "email", account.email(), "role", account.role(),
                "hospitalId", account.hospitalId() == null ? "" : account.hospitalId());
    }

    static void requireRole(Authentication authentication, String... allowedRoles) {
        MediBridgeIdentity identity = MediBridgeIdentity.from(authentication);
        if (Arrays.stream(allowedRoles).noneMatch(identity::hasRole)) {
            throw new ApiException(403, "ACCESS_DENIED", "Your account cannot perform this action.");
        }
    }

    private static String cookie(HttpServletRequest request, String name) {
        Cookie[] cookies = request.getCookies();
        if (cookies != null) {
            for (Cookie cookie : cookies) if (name.equals(cookie.getName())) return cookie.getValue();
        }
        return null;
    }
}
