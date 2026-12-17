CREATE TABLE hospitals (
    id VARCHAR(50) PRIMARY KEY,
    name VARCHAR(180) NOT NULL,
    city VARCHAR(100) NOT NULL,
    country VARCHAR(80) NOT NULL,
    verification_status VARCHAR(30) NOT NULL,
    specialties TEXT NOT NULL
);

CREATE TABLE treatments (
    id VARCHAR(50) PRIMARY KEY,
    name VARCHAR(160) NOT NULL,
    category VARCHAR(100) NOT NULL
);

CREATE TABLE enquiries (
    id VARCHAR(36) PRIMARY KEY,
    reference_number VARCHAR(40) NOT NULL UNIQUE,
    patient_name VARCHAR(120) NOT NULL,
    email VARCHAR(254) NOT NULL,
    country VARCHAR(100) NOT NULL,
    `language` VARCHAR(80) NOT NULL,
    treatment_id VARCHAR(50) NOT NULL REFERENCES treatments(id),
    preferred_city VARCHAR(100) NOT NULL DEFAULT '',
    message TEXT NOT NULL,
    processing_consent BOOLEAN NOT NULL,
    processing_consent_at DATETIME(6) NOT NULL,
    sharing_consent BOOLEAN NOT NULL DEFAULT FALSE,
    sharing_consent_at DATETIME(6),
    sharing_hospital_id VARCHAR(50) REFERENCES hospitals(id),
    assigned_hospital_id VARCHAR(50) REFERENCES hospitals(id),
    status VARCHAR(40) NOT NULL,
    hospital_response TEXT,
    response_disclaimer VARCHAR(200),
    response_issued_at DATETIME(6),
    estimate_reference VARCHAR(40),
    estimate_amount DECIMAL(12,2),
    estimate_currency CHAR(3),
    estimate_exclusions TEXT,
    estimate_valid_until DATE,
    estimate_issued_at DATETIME(6),
    appointment_at DATETIME(6),
    appointment_timezone VARCHAR(80),
    appointment_type VARCHAR(80),
    appointment_reference VARCHAR(40),
    coordination_origin VARCHAR(100),
    coordination_requested_date DATE,
    coordination_status VARCHAR(30),
    created_at DATETIME(6) NOT NULL
);

CREATE INDEX idx_enquiries_status ON enquiries(status);
CREATE INDEX idx_enquiries_patient_email ON enquiries(email);
CREATE INDEX idx_enquiries_assigned_hospital ON enquiries(assigned_hospital_id);

CREATE TABLE medical_documents (
    id VARCHAR(36) PRIMARY KEY,
    enquiry_id VARCHAR(36) NOT NULL REFERENCES enquiries(id),
    original_filename VARCHAR(120) NOT NULL,
    mime_type VARCHAR(80) NOT NULL,
    size_bytes BIGINT NOT NULL,
    sha256 CHAR(64) NOT NULL,
    scan_status VARCHAR(30) NOT NULL,
    file_content LONGBLOB NOT NULL,
    uploaded_at DATETIME(6) NOT NULL,
    shared_at DATETIME(6)
);

CREATE INDEX idx_documents_enquiry ON medical_documents(enquiry_id);

CREATE TABLE enquiry_status_history (
    id VARCHAR(36) PRIMARY KEY,
    event_order BIGINT NOT NULL AUTO_INCREMENT UNIQUE,
    enquiry_id VARCHAR(36) NOT NULL REFERENCES enquiries(id),
    previous_status VARCHAR(40),
    new_status VARCHAR(40) NOT NULL,
    actor VARCHAR(30) NOT NULL,
    reason VARCHAR(240) NOT NULL,
    occurred_at DATETIME(6) NOT NULL
);

CREATE INDEX idx_status_history_enquiry ON enquiry_status_history(enquiry_id, occurred_at);

CREATE TABLE audit_events (
    id VARCHAR(36) PRIMARY KEY,
    event_order BIGINT NOT NULL AUTO_INCREMENT UNIQUE,
    enquiry_id VARCHAR(36) REFERENCES enquiries(id),
    reference_number VARCHAR(40),
    actor VARCHAR(30) NOT NULL,
    action VARCHAR(80) NOT NULL,
    details TEXT NOT NULL,
    occurred_at DATETIME(6) NOT NULL
);

CREATE INDEX idx_audit_events_enquiry ON audit_events(enquiry_id, occurred_at);
