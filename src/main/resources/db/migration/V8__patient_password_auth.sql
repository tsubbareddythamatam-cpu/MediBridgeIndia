ALTER TABLE user_accounts
    ADD COLUMN password_hash VARCHAR(100);

ALTER TABLE email_otp_challenges
    DROP CHECK chk_otp_purpose;

ALTER TABLE email_otp_challenges
    ADD CONSTRAINT chk_otp_purpose
    CHECK (purpose IN ('PATIENT_LOGIN','PATIENT_REGISTRATION','PATIENT_PASSWORD_RESET','STAFF_MFA'));
