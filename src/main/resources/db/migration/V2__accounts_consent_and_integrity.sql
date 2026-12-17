CREATE TABLE user_accounts (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    email VARCHAR(254) NOT NULL UNIQUE,
    google_subject VARCHAR(255) UNIQUE,
    role VARCHAR(20) NOT NULL DEFAULT 'PATIENT',
    hospital_id VARCHAR(50),
    active BOOLEAN NOT NULL DEFAULT TRUE,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT chk_user_account_role CHECK (role IN ('PATIENT','ADMIN','HOSPITAL','COORDINATOR')),
    CONSTRAINT chk_hospital_account_link CHECK ((role = 'HOSPITAL' AND hospital_id IS NOT NULL)
        OR (role <> 'HOSPITAL' AND hospital_id IS NULL)),
    CONSTRAINT fk_user_account_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id)
);

CREATE INDEX idx_user_accounts_role ON user_accounts(role, active);

ALTER TABLE enquiries
    ADD COLUMN owner_user_id VARCHAR(36),
    ADD COLUMN processing_consent_withdrawn_at DATETIME(6);

INSERT INTO user_accounts(id,email,role,active,created_at)
SELECT UUID(),LOWER(email),'PATIENT',TRUE,MIN(created_at)
FROM enquiries
GROUP BY LOWER(email);

UPDATE enquiries e
JOIN user_accounts u ON u.email=LOWER(e.email)
SET e.owner_user_id=u.id;

ALTER TABLE enquiries
    ADD CONSTRAINT fk_enquiries_owner FOREIGN KEY (owner_user_id) REFERENCES user_accounts(id),
    ADD CONSTRAINT fk_enquiries_treatment FOREIGN KEY (treatment_id) REFERENCES treatments(id),
    ADD CONSTRAINT fk_enquiries_sharing_hospital FOREIGN KEY (sharing_hospital_id) REFERENCES hospitals(id),
    ADD CONSTRAINT fk_enquiries_assigned_hospital FOREIGN KEY (assigned_hospital_id) REFERENCES hospitals(id);

CREATE INDEX idx_enquiries_owner_created ON enquiries(owner_user_id, created_at);

ALTER TABLE medical_documents
    ADD CONSTRAINT fk_documents_enquiry FOREIGN KEY (enquiry_id) REFERENCES enquiries(id) ON DELETE CASCADE,
    ADD CONSTRAINT chk_document_size CHECK (size_bytes > 0 AND size_bytes <= 1048576),
    ADD CONSTRAINT uq_document_per_enquiry UNIQUE (enquiry_id);

ALTER TABLE enquiry_status_history
    ADD CONSTRAINT fk_status_history_enquiry FOREIGN KEY (enquiry_id) REFERENCES enquiries(id) ON DELETE CASCADE;

ALTER TABLE audit_events
    ADD CONSTRAINT fk_audit_events_enquiry FOREIGN KEY (enquiry_id) REFERENCES enquiries(id) ON DELETE SET NULL;

CREATE TABLE sharing_consent_events (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    enquiry_id VARCHAR(36) NOT NULL,
    patient_user_id VARCHAR(36) NOT NULL,
    hospital_id VARCHAR(50) NOT NULL,
    granted BOOLEAN NOT NULL,
    notice_version VARCHAR(40) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_consent_event_enquiry FOREIGN KEY (enquiry_id) REFERENCES enquiries(id) ON DELETE CASCADE,
    CONSTRAINT fk_consent_event_patient FOREIGN KEY (patient_user_id) REFERENCES user_accounts(id),
    CONSTRAINT fk_consent_event_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id)
);

CREATE INDEX idx_consent_events_enquiry ON sharing_consent_events(enquiry_id, occurred_at);

INSERT INTO sharing_consent_events(id,enquiry_id,patient_user_id,hospital_id,granted,notice_version,occurred_at)
SELECT UUID(),id,owner_user_id,sharing_hospital_id,TRUE,'legacy-v1',sharing_consent_at
FROM enquiries
WHERE sharing_consent=TRUE AND sharing_hospital_id IS NOT NULL AND owner_user_id IS NOT NULL;

CREATE TABLE processing_consent_events (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    enquiry_id VARCHAR(36) NOT NULL,
    patient_user_id VARCHAR(36) NOT NULL,
    granted BOOLEAN NOT NULL,
    notice_version VARCHAR(40) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_processing_event_enquiry FOREIGN KEY (enquiry_id) REFERENCES enquiries(id) ON DELETE CASCADE,
    CONSTRAINT fk_processing_event_patient FOREIGN KEY (patient_user_id) REFERENCES user_accounts(id)
);

CREATE INDEX idx_processing_events_enquiry ON processing_consent_events(enquiry_id, occurred_at);

INSERT INTO processing_consent_events(id,enquiry_id,patient_user_id,granted,notice_version,occurred_at)
SELECT UUID(),id,owner_user_id,processing_consent,'legacy-v1',processing_consent_at
FROM enquiries
WHERE owner_user_id IS NOT NULL;

CREATE TABLE email_otp_challenges (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    email VARCHAR(254) NOT NULL,
    user_id VARCHAR(36),
    purpose VARCHAR(30) NOT NULL,
    code_hash VARCHAR(100) NOT NULL,
    expires_at DATETIME(6) NOT NULL,
    attempts INT NOT NULL DEFAULT 0,
    consumed_at DATETIME(6),
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT chk_otp_purpose CHECK (purpose IN ('PATIENT_LOGIN','STAFF_MFA')),
    CONSTRAINT fk_otp_user FOREIGN KEY (user_id) REFERENCES user_accounts(id) ON DELETE CASCADE
);

CREATE INDEX idx_otp_email_purpose ON email_otp_challenges(email, purpose, created_at);
