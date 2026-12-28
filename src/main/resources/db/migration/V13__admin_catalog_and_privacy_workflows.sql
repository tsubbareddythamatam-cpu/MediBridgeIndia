ALTER TABLE hospitals
    ADD COLUMN address VARCHAR(500) NOT NULL DEFAULT '',
    ADD COLUMN facilities TEXT NOT NULL DEFAULT '[]',
    ADD COLUMN accreditations TEXT NOT NULL DEFAULT '[]',
    ADD COLUMN international_patient_department BOOLEAN NOT NULL DEFAULT FALSE,
    ADD COLUMN verified_contact_email VARCHAR(254) NOT NULL DEFAULT '',
    ADD COLUMN verified_contact_phone VARCHAR(40) NOT NULL DEFAULT '',
    ADD COLUMN partnership_status VARCHAR(20) NOT NULL DEFAULT 'PENDING',
    ADD COLUMN updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6);

CREATE INDEX idx_hospital_publication ON hospitals(verification_status, partnership_status, city);

ALTER TABLE treatments
    ADD COLUMN description VARCHAR(2000) NOT NULL DEFAULT '',
    ADD COLUMN publication_status VARCHAR(20) NOT NULL DEFAULT 'PUBLISHED',
    ADD COLUMN active BOOLEAN NOT NULL DEFAULT TRUE,
    ADD COLUMN updated_at DATETIME(6) NOT NULL DEFAULT CURRENT_TIMESTAMP(6),
    ADD CONSTRAINT chk_treatment_publication CHECK (publication_status IN ('DRAFT','PUBLISHED','ARCHIVED'));

CREATE INDEX idx_treatment_publication ON treatments(active, publication_status, category);

CREATE TABLE content_pages (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    slug VARCHAR(100) NOT NULL UNIQUE,
    title VARCHAR(180) NOT NULL,
    summary VARCHAR(500) NOT NULL,
    body TEXT NOT NULL,
    seo_title VARCHAR(180) NOT NULL DEFAULT '',
    seo_description VARCHAR(320) NOT NULL DEFAULT '',
    content_type VARCHAR(20) NOT NULL DEFAULT 'PAGE',
    publication_status VARCHAR(20) NOT NULL DEFAULT 'DRAFT',
    updated_by VARCHAR(36),
    created_at DATETIME(6) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_content_page_editor FOREIGN KEY (updated_by) REFERENCES user_accounts(id) ON DELETE SET NULL,
    CONSTRAINT chk_content_page_status CHECK (publication_status IN ('DRAFT','PUBLISHED','ARCHIVED')),
    CONSTRAINT chk_content_page_type CHECK (content_type IN ('PAGE','COUNTRY_GUIDE'))
);

CREATE INDEX idx_content_pages_status ON content_pages(publication_status, slug);

CREATE TABLE privacy_deletion_requests (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    patient_user_id VARCHAR(36),
    subject_email_hash CHAR(64) NOT NULL,
    status VARCHAR(20) NOT NULL DEFAULT 'REQUESTED',
    active_patient_user_id VARCHAR(36) GENERATED ALWAYS AS (
        CASE WHEN status='REQUESTED' THEN patient_user_id ELSE NULL END
    ) STORED,
    requested_at DATETIME(6) NOT NULL,
    reviewed_at DATETIME(6),
    reviewer_user_id VARCHAR(36),
    review_note VARCHAR(500) NOT NULL DEFAULT '',
    CONSTRAINT fk_deletion_request_patient FOREIGN KEY (patient_user_id) REFERENCES user_accounts(id) ON DELETE SET NULL,
    CONSTRAINT fk_deletion_request_reviewer FOREIGN KEY (reviewer_user_id) REFERENCES user_accounts(id) ON DELETE SET NULL,
    CONSTRAINT chk_deletion_request_status CHECK (status IN ('REQUESTED','REJECTED','COMPLETED'))
);

CREATE INDEX idx_deletion_requests_status ON privacy_deletion_requests(status, requested_at);
CREATE UNIQUE INDEX uq_active_deletion_request_patient ON privacy_deletion_requests(active_patient_user_id);

CREATE TABLE data_retention_policy (
    id TINYINT NOT NULL PRIMARY KEY,
    retention_days INT NOT NULL,
    enabled BOOLEAN NOT NULL,
    updated_by VARCHAR(36) NOT NULL,
    updated_at DATETIME(6) NOT NULL,
    CONSTRAINT fk_retention_policy_editor FOREIGN KEY (updated_by) REFERENCES user_accounts(id),
    CONSTRAINT chk_retention_policy_days CHECK (retention_days BETWEEN 30 AND 3650),
    CONSTRAINT chk_retention_policy_id CHECK (id = 1)
);

CREATE TABLE retention_job_runs (
    id VARCHAR(36) NOT NULL PRIMARY KEY,
    started_at DATETIME(6) NOT NULL,
    completed_at DATETIME(6) NOT NULL,
    deleted_enquiries INT NOT NULL,
    deleted_public_enquiries INT NOT NULL,
    deleted_home_healthcare_requests INT NOT NULL,
    policy_days INT NOT NULL
);
