package com.medibridge;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.oauth2.core.oidc.user.OidcUser;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class MediBridgeAccountService {
    private final JdbcTemplate jdbc;
    private final PasswordEncoder passwordEncoder;

    public MediBridgeAccountService(JdbcTemplate jdbc, PasswordEncoder passwordEncoder) {
        this.jdbc = jdbc;
        this.passwordEncoder = passwordEncoder;
    }

    @Transactional
    public Account resolveGoogleUser(OidcUser user) {
        String email = normalizeEmail(user.getEmail());
        if (!Boolean.TRUE.equals(user.getAttribute("email_verified"))) {
            throw new ApiException(403, "UNVERIFIED_EMAIL", "Verify your Google email before using MediBridgeIndia.");
        }
        String subject = user.getSubject();
        List<Account> bySubject = jdbc.query("""
                SELECT id,email,role,hospital_id,active FROM user_accounts WHERE google_subject=?
                """, this::accountRow, subject);
        if (!bySubject.isEmpty()) return ensureActive(bySubject.getFirst());

        List<Account> byEmail = jdbc.query("""
                SELECT id,email,role,hospital_id,active,google_subject FROM user_accounts WHERE email=?
                """, (rs, row) -> new Account(rs.getString("id"), rs.getString("email"),
                rs.getString("role"), rs.getString("hospital_id"), rs.getBoolean("active"),
                rs.getString("google_subject")), email);
        if (!byEmail.isEmpty()) {
            Account account = byEmail.getFirst();
            if (account.googleSubject() != null && !account.googleSubject().equals(subject)) {
                throw new ApiException(409, "IDENTITY_ALREADY_LINKED", "This email is linked to a different Google identity.");
            }
            jdbc.update("UPDATE user_accounts SET google_subject=? WHERE id=?", subject, account.id());
            return ensureActive(account.withGoogleSubject(subject));
        }
        String id = UUID.randomUUID().toString();
        try {
            jdbc.update("""
                    INSERT INTO user_accounts(id,email,google_subject,role,active,created_at)
                    VALUES(?,?,?,'PATIENT',TRUE,?)
                    """, id, email, subject, java.sql.Timestamp.from(OffsetDateTime.now(ZoneOffset.UTC).toInstant()));
        } catch (DuplicateKeyException exception) {
            throw new ApiException(409, "IDENTITY_CONFLICT", "The Google identity could not be linked to an account.");
        }
        return new Account(id, email, "PATIENT", null, true, subject);
    }

    public Account findByEmail(String email) {
        List<Account> accounts = jdbc.query("""
                SELECT id,email,role,hospital_id,active,google_subject FROM user_accounts WHERE email=?
                """, (rs, row) -> new Account(rs.getString("id"), rs.getString("email"),
                rs.getString("role"), rs.getString("hospital_id"), rs.getBoolean("active"),
                rs.getString("google_subject")), normalizeEmail(email));
        return accounts.stream().findFirst().orElse(null);
    }

    public Account findById(String id) {
        List<Account> accounts = jdbc.query("""
                SELECT id,email,role,hospital_id,active,google_subject FROM user_accounts WHERE id=?
                """, (rs, row) -> new Account(rs.getString("id"), rs.getString("email"),
                rs.getString("role"), rs.getString("hospital_id"), rs.getBoolean("active"),
                rs.getString("google_subject")), id);
        return accounts.stream().findFirst().orElse(null);
    }

    @Transactional
    public Account authenticatePatient(String email, String password) {
        String normalized = normalizeEmail(email);
        List<AccountWithPassword> accounts = jdbc.query("""
                SELECT id,email,role,hospital_id,active,google_subject,password_hash FROM user_accounts WHERE email=?
                """, (rs, row) -> new AccountWithPassword(
                    new Account(rs.getString("id"), rs.getString("email"), rs.getString("role"),
                        rs.getString("hospital_id"), rs.getBoolean("active"), rs.getString("google_subject")),
                    rs.getString("password_hash")), normalized);
        AccountWithPassword match = accounts.stream().findFirst().orElse(null);
        if (match == null || !"PATIENT".equals(match.account().role()) || !match.account().active()
                || match.passwordHash() == null || !passwordEncoder.matches(password == null ? "" : password, match.passwordHash())) {
            throw new ApiException(401, "INVALID_PASSWORD_LOGIN", "Email or password is incorrect.");
        }
        return match.account();
    }

    @Transactional
    public void resetPatientPassword(String email, String password) {
        String normalized = normalizeEmail(email);
        Account account = findByEmail(normalized);
        if (account == null || !"PATIENT".equals(account.role()) || !account.active()) {
            throw new ApiException(400, "INVALID_PASSWORD_RESET", "No active patient account exists for this email.");
        }
        jdbc.update("UPDATE user_accounts SET password_hash=? WHERE id=?",
                passwordEncoder.encode(validPassword(password)), account.id());
    }

    @Transactional
    public Account registerPatient(String email) {
        return registerPatient(email, null);
    }

    @Transactional
    public Account registerPatient(String email, String password) {
        String normalized = normalizeEmail(email);
        if (findByEmail(normalized) != null) {
            throw new ApiException(409, "ACCOUNT_EXISTS", "An account already exists for this email. Sign in instead.");
        }
        String id = UUID.randomUUID().toString();
        String passwordHash = password == null ? null : passwordEncoder.encode(validPassword(password));
        try {
            jdbc.update("""
                    INSERT INTO user_accounts(id,email,password_hash,role,active,created_at)
                    VALUES(?,?,?,'PATIENT',TRUE,?)
                    """, id, normalized, passwordHash, java.sql.Timestamp.from(OffsetDateTime.now(ZoneOffset.UTC).toInstant()));
        } catch (DuplicateKeyException exception) {
            throw new ApiException(409, "ACCOUNT_EXISTS", "An account already exists for this email. Sign in instead.");
        }
        return new Account(id, normalized, "PATIENT", null, true, null);
    }

    @Transactional
    public Account bootstrapAdmin(String email) {
        if (email == null || email.isBlank()) return null;
        String normalized = normalizeEmail(email);
        Account existing = findByEmail(normalized);
        if (existing != null) {
            jdbc.update("UPDATE user_accounts SET role='ADMIN',hospital_id=NULL,active=TRUE WHERE id=?", existing.id());
            return new Account(existing.id(), existing.email(), "ADMIN", null, true, existing.googleSubject());
        }
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO user_accounts(id,email,role,active,created_at)
                VALUES(?,?,'ADMIN',TRUE,?)
                """, id, normalized, java.sql.Timestamp.from(OffsetDateTime.now(ZoneOffset.UTC).toInstant()));
        return new Account(id, normalized, "ADMIN", null, true, null);
    }

    @Transactional
    public Account provisionStaff(Map<String, Object> body) {
        String email = normalizeEmail(required(body, "email", 254));
        String role = required(body, "role", 20).toUpperCase();
        if (!List.of("ADMIN", "HOSPITAL", "COORDINATOR", "CONTENT_MANAGER").contains(role)) {
            throw new ApiException(400, "VALIDATION_ERROR",
                    "Staff role must be ADMIN, HOSPITAL, COORDINATOR, or CONTENT_MANAGER.");
        }
        String hospitalId = null;
        if ("HOSPITAL".equals(role)) {
            hospitalId = required(body, "hospitalId", 50);
            if (jdbc.queryForList("""
                    SELECT id FROM hospitals WHERE id=? AND verification_status='VERIFIED' AND partnership_status='ACTIVE'
                    """, hospitalId).isEmpty()) {
                throw new ApiException(400, "VALIDATION_ERROR", "Select an active verified hospital.");
            }
        }
        Account existing = findByEmail(email);
        if (existing != null) {
            jdbc.update("UPDATE user_accounts SET role=?,hospital_id=?,active=TRUE WHERE id=?",
                    role, hospitalId, existing.id());
            return new Account(existing.id(), email, role, hospitalId, true, existing.googleSubject());
        }
        String id = UUID.randomUUID().toString();
        jdbc.update("""
                INSERT INTO user_accounts(id,email,role,hospital_id,active,created_at)
                VALUES(?,?,?,?,TRUE,?)
                """, id, email, role, hospitalId,
                java.sql.Timestamp.from(OffsetDateTime.now(ZoneOffset.UTC).toInstant()));
        return new Account(id, email, role, hospitalId, true, null);
    }

    private Account ensureActive(Account account) {
        if (!account.active()) throw new ApiException(403, "ACCOUNT_DISABLED", "This account is disabled.");
        return account;
    }

    private Account accountRow(java.sql.ResultSet rs, int row) throws java.sql.SQLException {
        return new Account(rs.getString("id"), rs.getString("email"), rs.getString("role"),
                rs.getString("hospital_id"), rs.getBoolean("active"), null);
    }

    private static String normalizeEmail(String email) {
        if (email == null || !email.matches("^[^\\s@]+@[^\\s@]+\\.[^\\s@]+$") || email.length() > 254) {
            throw new ApiException(400, "VALIDATION_ERROR", "Enter a valid email address.");
        }
        return email.trim().toLowerCase(java.util.Locale.ROOT);
    }

    private static String required(Map<String, Object> body, String key, int maxLength) {
        Object value = body.get(key);
        if (!(value instanceof String text) || text.isBlank() || text.trim().length() > maxLength) {
            throw new ApiException(400, "VALIDATION_ERROR", key + " is required and must be at most " + maxLength + " characters.");
        }
        return text.trim();
    }

    private static String validPassword(String password) {
        if (password == null || password.length() < 8 || password.length() > 128) {
            throw new ApiException(400, "VALIDATION_ERROR", "Password must be 8 to 128 characters.");
        }
        return password;
    }

    public record Account(String id, String email, String role, String hospitalId,
                          boolean active, String googleSubject) {
        Account withGoogleSubject(String subject) {
            return new Account(id, email, role, hospitalId, active, subject);
        }
    }

    private record AccountWithPassword(Account account, String passwordHash) {}
}
