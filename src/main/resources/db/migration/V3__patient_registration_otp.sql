ALTER TABLE email_otp_challenges
    DROP CHECK chk_otp_purpose;

ALTER TABLE email_otp_challenges
    ADD CONSTRAINT chk_otp_purpose
    CHECK (purpose IN ('PATIENT_LOGIN','PATIENT_REGISTRATION','STAFF_MFA'));
