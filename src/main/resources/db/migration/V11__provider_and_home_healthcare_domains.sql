ALTER TABLE user_accounts DROP CHECK chk_user_account_role;

ALTER TABLE user_accounts
    ADD CONSTRAINT chk_user_account_role
    CHECK (role IN ('PATIENT','ADMIN','HOSPITAL','COORDINATOR','CONTENT_MANAGER'));

CREATE TABLE doctors (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    full_name VARCHAR(180) NOT NULL,
    qualifications VARCHAR(500) NOT NULL,
    specialty VARCHAR(120) NOT NULL,
    experience_years SMALLINT NOT NULL,
    hospital_id VARCHAR(50) NOT NULL,
    languages TEXT NOT NULL,
    consultation_availability VARCHAR(500) NOT NULL DEFAULT '',
    credential_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    publication_consent BOOLEAN NOT NULL DEFAULT FALSE,
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_doctor_hospital FOREIGN KEY (hospital_id) REFERENCES hospitals(id),
    CONSTRAINT chk_doctor_experience CHECK (experience_years BETWEEN 0 AND 80),
    CONSTRAINT chk_doctor_credential_status CHECK (credential_status IN ('PENDING','VERIFIED','REJECTED'))
);

CREATE INDEX idx_doctors_public_directory
    ON doctors(credential_status, publication_consent, specialty);

CREATE TABLE healthcare_providers (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    name VARCHAR(180) NOT NULL,
    service_type VARCHAR(40) NOT NULL,
    city VARCHAR(100) NOT NULL,
    verification_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    contact_email VARCHAR(254) NOT NULL,
    created_at DATETIME(6) NOT NULL,
    CONSTRAINT chk_healthcare_provider_service CHECK (
        service_type IN ('NURSE','DOCTOR_HOME_VISIT','PHYSIOTHERAPY','SAMPLE_COLLECTION','ELDERLY_CARE','POST_SURGERY_FOLLOW_UP')),
    CONSTRAINT chk_healthcare_provider_status CHECK (verification_status IN ('PENDING','VERIFIED','REJECTED'))
);

CREATE TABLE home_healthcare_requests (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    reference_number VARCHAR(40) NOT NULL UNIQUE,
    patient_user_id VARCHAR(36) NOT NULL,
    service_type VARCHAR(40) NOT NULL,
    city VARCHAR(100) NOT NULL,
    preferred_date DATE,
    message VARCHAR(1000) NOT NULL DEFAULT '',
    processing_consent BOOLEAN NOT NULL,
    consent_notice_version VARCHAR(40) NOT NULL,
    consent_at DATETIME(6) NOT NULL,
    assigned_provider_id VARCHAR(36),
    status VARCHAR(30) NOT NULL DEFAULT 'REQUESTED',
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_healthcare_request_patient FOREIGN KEY (patient_user_id) REFERENCES user_accounts(id),
    CONSTRAINT fk_healthcare_request_provider FOREIGN KEY (assigned_provider_id) REFERENCES healthcare_providers(id),
    CONSTRAINT chk_healthcare_request_service CHECK (
        service_type IN ('NURSE','DOCTOR_HOME_VISIT','PHYSIOTHERAPY','SAMPLE_COLLECTION','ELDERLY_CARE','POST_SURGERY_FOLLOW_UP')),
    CONSTRAINT chk_healthcare_request_status CHECK (
        status IN ('REQUESTED','REVIEWING','ASSIGNED','CONFIRMED','IN_PROGRESS','COMPLETED','CANCELLED','DECLINED')),
    CONSTRAINT chk_healthcare_request_consent CHECK (processing_consent = TRUE)
);

CREATE INDEX idx_healthcare_requests_patient ON home_healthcare_requests(patient_user_id, created_at);
CREATE INDEX idx_healthcare_requests_status ON home_healthcare_requests(status, created_at);

CREATE TABLE home_healthcare_request_history (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    request_id VARCHAR(36) NOT NULL,
    previous_status VARCHAR(30),
    new_status VARCHAR(30) NOT NULL,
    actor VARCHAR(40) NOT NULL,
    note VARCHAR(240) NOT NULL,
    occurred_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_healthcare_history_request FOREIGN KEY (request_id)
        REFERENCES home_healthcare_requests(id) ON DELETE CASCADE
);
