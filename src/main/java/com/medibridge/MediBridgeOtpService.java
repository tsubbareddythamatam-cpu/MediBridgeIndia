package com.medibridge;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MediBridgeOtpService {
    private static final SecureRandom RANDOM = new SecureRandom();
    private final JdbcTemplate jdbc;
    private final MediBridgeAccountService accounts;
    private final PasswordEncoder passwordEncoder;
    private final ObjectProvider<JavaMailSender> mailSenders;
    private final String sender;
    private final String smtpHost;

    public MediBridgeOtpService(
            JdbcTemplate jdbc,
            MediBridgeAccountService accounts,
            PasswordEncoder passwordEncoder,
            ObjectProvider<JavaMailSender> mailSenders,
            @Value("${MEDIBRIDGE_MAIL_FROM:${spring.mail.username:}}") String sender,
            @Value("${MEDIBRIDGE_SMTP_HOST:${spring.mail.host:}}") String smtpHost) {
        this.jdbc = jdbc;
        this.accounts = accounts;
        this.passwordEncoder = passwordEncoder;
        this.mailSenders = mailSenders;
        this.sender = sender;
        this.smtpHost = smtpHost;
    }

    @Transactional
    public void requestPatientOtp(String email) {
        String normalized = normalizeEmail(email);
        MediBridgeAccountService.Account account = accounts.findByEmail(normalized);
        if (account == null || !"PATIENT".equals(account.role()) || !account.active()) return;
        issue(normalized, account.id(), "PATIENT_LOGIN");
    }

    @Transactional
    public void requestPatientRegistrationOtp(String email) {
        String normalized = normalizeEmail(email);
        if (accounts.findByEmail(normalized) != null) return;
        issue(normalized, null, "PATIENT_REGISTRATION");
    }

    @Transactional
    public void requestPatientPasswordResetOtp(String email) {
        String normalized = normalizeEmail(email);
        MediBridgeAccountService.Account account = accounts.findByEmail(normalized);
        if (account == null || !"PATIENT".equals(account.role()) || !account.active()) return;
        issue(normalized, account.id(), "PATIENT_PASSWORD_RESET");
    }

    @Transactional
    public String issueStaffMfa(MediBridgeAccountService.Account account) {
        if ("PATIENT".equals(account.role()) || !account.active()) {
            throw new ApiException(403, "STAFF_MFA_REQUIRED", "Staff sign-in requires a provisioned active staff account.");
        }
        return issue(account.email(), account.id(), "STAFF_MFA");
    }

    @Transactional(noRollbackFor = ApiException.class)
    public MediBridgeAccountService.Account verifyPatientOtp(String email, String code) {
        String normalized = normalizeEmail(email);
        verifyCode(normalized, "PATIENT_LOGIN", code, null);
        MediBridgeAccountService.Account account = accounts.findByEmail(normalized);
        if (account == null || !"PATIENT".equals(account.role()) || !account.active()) {
            throw new ApiException(403, "PATIENT_LOGIN_REQUIRED", "Use patient registration or an active patient account to sign in.");
        }
        return account;
    }

    @Transactional(noRollbackFor = ApiException.class)
    public MediBridgeAccountService.Account verifyPatientRegistrationOtp(String email, String code) {
        String normalized = normalizeEmail(email);
        verifyCode(normalized, "PATIENT_REGISTRATION", code, null);
        return accounts.registerPatient(normalized);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public MediBridgeAccountService.Account verifyPatientRegistrationOtp(String email, String code, String password) {
        String normalized = normalizeEmail(email);
        verifyCode(normalized, "PATIENT_REGISTRATION", code, null);
        return accounts.registerPatient(normalized, password);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public MediBridgeAccountService.Account verifyPatientPasswordResetOtp(String email, String code, String password) {
        String normalized = normalizeEmail(email);
        verifyCode(normalized, "PATIENT_PASSWORD_RESET", code, null);
        accounts.resetPatientPassword(normalized, password);
        return accounts.findByEmail(normalized);
    }

    @Transactional(noRollbackFor = ApiException.class)
    public MediBridgeAccountService.Account verifyStaffOtp(String challengeId, String code) {
        if (challengeId == null || challengeId.isBlank()) {
            throw new ApiException(401, "MFA_REQUIRED", "Complete Google sign-in before entering the staff MFA code.");
        }
        Challenge challenge = findChallenge(challengeId, "STAFF_MFA", null);
        verifyCode(challenge.email(), "STAFF_MFA", code, challengeId);
        MediBridgeAccountService.Account account = accounts.findByEmail(challenge.email());
        if (account == null || !account.id().equals(challenge.userId())
                || "PATIENT".equals(account.role()) || !account.active()) {
            throw new ApiException(403, "STAFF_MFA_REQUIRED", "The staff identity is not active.");
        }
        return account;
    }

    private String issue(String email, String userId, String purpose) {
        if (mailSenders.getIfAvailable() == null || sender.isBlank() || smtpHost.isBlank()) {
            throw new ApiException(503, "EMAIL_DELIVERY_UNAVAILABLE",
                    "Email OTP is unavailable until SMTP delivery is configured.");
        }
        Timestamp now = Timestamp.from(OffsetDateTime.now(ZoneOffset.UTC).toInstant());
        Integer recent = jdbc.queryForObject("""
                SELECT COUNT(*) FROM email_otp_challenges
                WHERE email=? AND purpose=? AND created_at>?
                """, Integer.class, email, purpose, Timestamp.from(now.toInstant().minusSeconds(60)));
        if (recent != null && recent > 0) {
            throw new ApiException(429, "OTP_RATE_LIMITED", "Wait at least 60 seconds before requesting another code.");
        }
        String code = "%06d".formatted(RANDOM.nextInt(1_000_000));
        String challengeId = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO email_otp_challenges(id,email,user_id,purpose,code_hash,expires_at,attempts,created_at)
                VALUES(?,?,?,?,?,?,0,?)
                """, challengeId, email, userId, purpose, passwordEncoder.encode(code),
                Timestamp.from(now.toInstant().plusSeconds(600)), now);
        SimpleMailMessage message = new SimpleMailMessage();
        message.setFrom(sender);
        message.setTo(email);
        message.setSubject("Your MediBridgeIndia sign-in code");
        message.setText("Your verification code is " + code + ". It expires in 10 minutes. "
                + "If you did not request this, you can ignore this email.");
        mailSenders.getObject().send(message);
        return challengeId;
    }

    private void verifyCode(String email, String purpose, String code, String challengeId) {
        if (code == null || !code.matches("\\d{6}")) {
            throw new ApiException(400, "INVALID_OTP", "Enter the six-digit verification code.");
        }
        Challenge challenge = findChallenge(challengeId, purpose, email);
        Timestamp now = Timestamp.from(OffsetDateTime.now(ZoneOffset.UTC).toInstant());
        if (challenge.expiresAt().before(now) || challenge.attempts() >= 5 || challenge.consumedAt() != null) {
            throw new ApiException(400, "INVALID_OTP", "The verification code is expired or no longer valid.");
        }
        if (!passwordEncoder.matches(code, challenge.codeHash())) {
            jdbc.update("UPDATE email_otp_challenges SET attempts=attempts+1 WHERE id=? AND attempts<5",
                    challenge.id());
            throw new ApiException(400, "INVALID_OTP", "The verification code is incorrect or expired.");
        }
        int consumed = jdbc.update("""
                UPDATE email_otp_challenges SET consumed_at=?
                WHERE id=? AND consumed_at IS NULL AND expires_at>? AND attempts<5
                """, now, challenge.id(), now);
        if (consumed != 1) throw new ApiException(400, "INVALID_OTP", "The verification code was already used.");
    }

    private Challenge findChallenge(String id, String purpose, String email) {
        String sql = "SELECT id,email,user_id,code_hash,expires_at,attempts,consumed_at FROM email_otp_challenges WHERE purpose=?"
                + (id == null ? " AND email=? ORDER BY created_at DESC LIMIT 1" : " AND id=?");
        Object parameter = id == null ? email : id;
        List<Challenge> rows = jdbc.query(sql, (rs, row) -> new Challenge(
                rs.getString("id"), rs.getString("email"), rs.getString("user_id"),
                rs.getString("code_hash"), rs.getTimestamp("expires_at"),
                rs.getInt("attempts"), rs.getTimestamp("consumed_at")), purpose, parameter);
        if (rows.isEmpty()) throw new ApiException(400, "INVALID_OTP", "The verification code is incorrect or expired.");
        return rows.getFirst();
    }

    private static String normalizeEmail(String email) {
        if (email == null || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") || email.length() > 254) {
            throw new ApiException(400, "VALIDATION_ERROR", "Enter a valid email address.");
        }
        return email.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private record Challenge(String id, String email, String userId, String codeHash,
                             Timestamp expiresAt, int attempts, Timestamp consumedAt) {}
}
